package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.query.AssignmentQuery
import stayready.change.domain.AssignmentBasis
import stayready.change.domain.AssignmentResult
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.change.domain.RoomProposal
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.Outcome
import stayready.platform.application.fieldText
import stayready.platform.application.version
import stayready.readiness.application.command.CheckEffect
import stayready.readiness.application.command.CompletedCheck
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class DispatchAssignmentService(
    private val changes: RoomChangeRepository,
    private val assignments: AssignmentQuery,
    private val history: ReservationHistory,
    private val mapper: JsonMapper,
) : DispatchGuard,
    OperationEffect,
    CheckEffect {
    private data class Approved(
        val change: RoomChange,
        val proposal: RoomProposal,
        val basis: AssignmentBasis,
    )

    private fun approved(command: Command): Approved? {
        val id = command.changeId ?: return null
        val basis = assignments.approved(command.property, command.reservation, id, command.target) ?: return null
        if (basis.cancelled) return null
        val query = RoomChangeFindQuery(command.property, command.reservation, changeId = id)
        val change = changes.findRoomChanges(query).singleOrNull() ?: return null
        if (!change.awaitingAssignment(command.target)) return null
        val proposal = change.proposals.single { it.id == command.target }
        val body = mapper.readTree(command.json)
        if (command.basis != proposal.version || body.path("proposalId").asString("") != proposal.id ||
            body.path("roomId").asString("") != proposal.room ||
            body.path("checkInDate").asString("") != proposal.checkIn.toString() ||
            body.path("checkOutDate").asString("") != proposal.checkOut.toString() ||
            !body.path("expectedReservationVersion").isIntegralNumber ||
            body.path("expectedReservationVersion").asLong() != proposal.version
        ) {
            return null
        }
        return Approved(change, proposal, basis)
    }

    override fun eligible(command: Command): Boolean {
        if (command.kind != "assignment-change") return true
        val basis = approved(command)?.basis ?: return false
        return basis.samePeriod && basis.reservationVersion == command.basis
    }

    override fun reconcile(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        if (outcome.status == "succeeded" || outcome.status == "permanent-failure") apply(attempt, outcome, at)
    }

    override fun apply(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        val command = attempt.command
        if (command.kind != "assignment-change" || outcome.status !in setOf("succeeded", "permanent-failure")) return
        val (change, proposal, basis) = approved(command) ?: return
        val result =
            when {
                outcome.status == "succeeded" -> {
                    val receipt = mapper.readTree(requireNotNull(outcome.resultJson))
                    if (receipt.fieldText("roomId") != proposal.room) return
                    basis
                        .confirm(
                            proposal,
                            requireNotNull(receipt.version("reservationVersion")),
                            requireNotNull(receipt.version("assignmentVersion")),
                        )
                }

                outcome.reason == "operation-conflict" -> {
                    AssignmentResult.Conflict
                }

                else -> {
                    AssignmentResult.Held(outcome.reason ?: "permanent-failure")
                }
            }
        if (!change.resolveAssignment(proposal.id, result, at)) return
        changes.saveRoomChange(change)
        val conflict = result == AssignmentResult.Conflict
        val kind = if (conflict) "room-proposal" else "room-change"
        val state = if (conflict) "superseded" else change.stage.code
        history
            .record(
                HistoryEntry(
                    change.property,
                    change.reservation,
                    at,
                    kind,
                    state,
                    change.blockedReason ?: outcome.reason,
                    change.id,
                    attempt.key,
                ),
            )
    }

    override fun apply(check: CompletedCheck) {
        val ticket = check.work.ticket
        val query = RoomChangeFindQuery(ticket.property, ticket.reservation)
        for (change in changes.findRoomChanges(query)) {
            val proposal = change.proposals.singleOrNull { it.status == "approved" } ?: continue
            val current = assignments.approved(change.property, change.reservation, change.id, proposal.id) ?: continue
            if (!change.checkAssignment(current, check.at)) continue
            changes.saveRoomChange(change)
            history
                .record(
                    HistoryEntry(
                        change.property,
                        change.reservation,
                        check.at,
                        "room-change",
                        change.stage.code,
                        change.blockedReason,
                        change.id,
                    ),
                )
        }
    }
}
