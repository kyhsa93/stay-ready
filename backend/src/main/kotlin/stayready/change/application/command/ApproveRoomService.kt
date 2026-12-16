package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.query.ApprovalQuery
import stayready.change.application.query.ApprovalTarget
import stayready.change.application.query.FindCandidatesService
import stayready.change.domain.Approval
import stayready.change.domain.ApprovalEvidence
import stayready.change.domain.Refusal
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.dispatch.application.Command
import stayready.dispatch.application.OperationLedger
import stayready.platform.application.ApiFailure
import stayready.platform.application.BusinessDay
import stayready.platform.application.Transactions
import stayready.readiness.application.query.GetReservationFactsService
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.temporal.ChronoUnit

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ApproveRoomService(
    private val approvals: ApprovalQuery,
    private val reservations: GetReservationFactsService,
    private val candidates: FindCandidatesService,
    private val changes: RoomChangeRepository,
    private val ledger: OperationLedger,
    private val history: ReservationHistory,
    private val tx: Transactions,
    private val clock: Clock,
    private val mapper: JsonMapper,
) {
    fun execute(request: ApproveRoomCommand): ApproveRoomResult {
        val before = target(request)
        existing(before, request)?.let { return it }
        val evidence = collect(before)
        return tx.withArrivalLock(request.property, before.reservation) {
            val current = target(request)
            existing(current, request)?.let { return@withArrivalLock it }
            if (current.reservation != before.reservation || current.room != before.room) throw ApiFailure.missing()
            decide(request, current, evidence)
        } ?: throw ApiFailure.missing()
    }

    private fun target(request: ApproveRoomCommand) =
        approvals.find(request.property, request.changeId, request.proposalId) ?: throw ApiFailure.missing()

    private fun existing(
        target: ApprovalTarget,
        request: ApproveRoomCommand,
    ): ApproveRoomResult? {
        if (target.expectedVersion != request.expectedVersion) {
            return ApproveRoomResult.Rejected(if (target.approvedAt == null) Refusal.CHANGED else Refusal.CONFLICT)
        }
        return target.approvedAt?.let { ApproveRoomResult.Accepted(target.room, it, false) }
    }

    private fun collect(target: ApprovalTarget): ApprovalEvidence? {
        if (!target.pending || target.cancelled || target.version != target.expectedVersion) return null
        val latest = reservations.find(target.stay.propertyId, target.reservation) ?: return null
        val start = BusinessDay.at(latest.checkInAt, target.timeZone).date
        if (start >= latest.checkOut) return null
        val stay = target.stay.copy(requiredRoomGrade = latest.grade, checkIn = start, checkOut = latest.checkOut)
        val rooms =
            if (!latest.cancelled && latest.version == target.version &&
                stay == target.stay
            ) {
                candidates.collect(stay, target.room)
            } else {
                null
            }
        return ApprovalEvidence(latest.version, latest.cancelled, latest.observedAt, stay, rooms)
    }

    private fun decide(
        request: ApproveRoomCommand,
        target: ApprovalTarget,
        evidence: ApprovalEvidence?,
    ): ApproveRoomResult {
        val query = RoomChangeFindQuery(request.property, target.reservation, changeId = request.changeId)
        val change = changes.findRoomChanges(query).singleOrNull() ?: throw ApiFailure.missing()
        val at = clock.instant().truncatedTo(ChronoUnit.MICROS)
        val approval = Approval(request.proposalId, request.actor, at)
        val before = change.proposals
        val refusal = change.approve(approval, target.stay, target.version, target.cancelled, evidence)
        if (before != change.proposals) {
            changes.saveRoomChange(change)
            for (proposal in change.proposals.filterNot(before::contains)) {
                val reason = listOfNotNull(proposal.id, proposal.invalidationReason).joinToString(" ")
                history
                    .record(
                        HistoryEntry(request.property, target.reservation, at, "room-proposal", proposal.status, reason, request.changeId),
                    )
            }
        }
        if (refusal != null) return ApproveRoomResult.Rejected(refusal)
        checkNotNull(ledger.schedule(command(request, target), at))
        return ApproveRoomResult.Accepted(target.room, at, true)
    }

    private fun command(
        request: ApproveRoomCommand,
        target: ApprovalTarget,
    ): Command {
        val json =
            mapper.writeValueAsString(
                mapOf(
                    "proposalId" to request.proposalId,
                    "roomId" to target.room,
                    "expectedReservationVersion" to request.expectedVersion,
                    "checkInDate" to target.stay.checkIn.toString(),
                    "checkOutDate" to target.stay.checkOut.toString(),
                ),
            )
        return Command(
            request.property,
            target.reservation,
            "assignment-change",
            request.expectedVersion,
            request.proposalId,
            json,
            request.changeId,
        )
    }
}
