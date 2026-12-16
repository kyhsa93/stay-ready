package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.query.AccessPreparation
import stayready.change.application.query.AccessQuery
import stayready.change.application.query.GetGrantReviewsService
import stayready.change.domain.GrantReview
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.Outcome
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PrepareAccessService(
    private val revocations: RevokeGrantsService,
    private val reviews: GetGrantReviewsService,
    private val changes: RoomChangeRepository,
    private val access: AccessQuery,
    private val ledger: OperationLedger,
    private val history: ReservationHistory,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : DispatchGuard,
    OperationEffect {
    fun runNext() = revocations.runNext(::schedule)

    private fun schedule(review: GrantReview): Boolean {
        if (review.alreadyIssued) return false
        val plan = access.find(review.changeId) ?: return false
        if (plan.review != review || !plan.needsScheduling()) return false
        val at = clock.instant()
        if (!plan.preparing) {
            val query = RoomChangeFindQuery(review.property, review.reservation, changeId = review.changeId)
            val change = changes.findRoomChanges(query).singleOrNull() ?: return false
            if (!change.prepareAccess(review, at)) return false
            save(change, at)
        }
        val body = mapper.writeValueAsString(payload(plan))
        val command =
            Command(
                review.property,
                review.reservation,
                "access-grant",
                review.version,
                review.room,
                body,
                review.changeId,
                review.generation,
            )
        checkNotNull(ledger.schedule(command, at))
        return true
    }

    private fun payload(plan: AccessPreparation) =
        mapOf(
            "reservationId" to plan.review.reservation,
            "assignmentVersion" to plan.review.version,
            "roomId" to plan.review.room,
            "checkInDate" to plan.checkIn.toString(),
            "checkOutDate" to plan.checkOut.toString(),
        )

    private fun current(command: Command): GrantReview? {
        val plan = access.find(command.changeId ?: return null) ?: return null
        val review = plan.review
        if (!plan.preparing || review.property != command.property || review.reservation != command.reservation ||
            review.version != command.basis || review.room != command.target || review.generation != command.generation
        ) {
            return null
        }
        return review.takeIf { mapper.readTree(command.json) == mapper.readTree(mapper.writeValueAsString(payload(plan))) }
    }

    override fun prepare(attempt: Attempt): Boolean {
        if (attempt.command.kind != "access-grant") return true
        val review = current(attempt.command) ?: return false
        val evidence = reviews.collect(review) ?: return false
        return review.targets(evidence, clock.instant())?.isEmpty() == true && evidence.grants.none { it.version == review.version }
    }

    override fun eligible(command: Command) = command.kind != "access-grant" || current(command) != null

    override fun reconcile(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        val command = attempt.command
        if (command.kind != "access-grant" || outcome.status != "permanent-failure") return
        val review = access.find(command.changeId ?: return)?.review ?: return
        if (review.room == command.target && review.version == command.basis) apply(attempt, outcome, at)
    }

    override fun apply(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        val command = attempt.command
        if (command.kind != "access-grant" || outcome.status != "permanent-failure") return
        val query = RoomChangeFindQuery(command.property, command.reservation, changeId = command.changeId ?: return)
        val change = changes.findRoomChanges(query).singleOrNull() ?: return
        if (change.failAccess(command.basis, command.target, outcome.reason ?: "permanent-failure", at)) save(change, at)
    }

    private fun save(
        change: RoomChange,
        at: Instant,
    ) {
        changes.saveRoomChange(change)
        history
            .record(
                HistoryEntry(change.property, change.reservation, at, "room-change", change.stage.code, change.blockedReason, change.id),
            )
    }
}
