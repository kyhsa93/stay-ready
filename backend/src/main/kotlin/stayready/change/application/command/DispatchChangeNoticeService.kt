package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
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
import stayready.dispatch.application.command.BuildGuestNoticeService
import stayready.platform.application.Transactions
import stayready.readiness.application.command.CheckStore
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.command.VerifyGuestNoticeService
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class DispatchChangeNoticeService(
    private val access: AccessPreparationState,
    private val changes: RoomChangeRepository,
    private val ledger: OperationLedger,
    private val commands: BuildGuestNoticeService,
    private val verify: VerifyGuestNoticeService,
    private val history: ReservationHistory,
    private val checks: CheckStore,
    private val tx: Transactions,
    private val clock: Clock,
    private val mapper: JsonMapper,
) : DispatchGuard,
    OperationEffect {
    fun runNext() = access.prepared().any(::schedule)

    private fun command(review: GrantReview) =
        with(review) {
            commands.create(property, reservation, version, room, changeId, generation)
        }

    private fun change(review: GrantReview) =
        with(review) {
            changes.findRoomChanges(RoomChangeFindQuery(property, reservation, changeId = changeId)).singleOrNull()
        }

    private fun schedule(plan: PreparedAccess): Boolean {
        val review = plan.review
        val status = plan.noticeStatus
        if (plan.dispatching && plan.noticeGeneration == review.generation) return false
        val command = command(review)
        if (status == null && !verify.ready(command, plan.grantId, null, false)) return false
        return tx.withArrivalLock(review.property, review.reservation) {
            if (plan !in access.prepared()) return@withArrivalLock false
            val now = clock.instant()
            val change = change(review) ?: return@withArrivalLock false
            if (!plan.dispatching) {
                if (!change.dispatchNotice(review, now)) return@withArrivalLock false
                save(change, now)
            }
            val key = checkNotNull(ledger.schedule(command, now))
            if (status == "succeeded" || status == "permanent-failure") {
                finish(review, key, if (status == "succeeded") null else "permanent-failure", now)
            }
            true
        } ?: false
    }

    private fun Command.linked() = kind == "guest-notice" && changeId != null

    private fun current(command: Command): PreparedAccess? {
        val plan = access.prepared().singleOrNull { it.dispatching && it.review.changeId == command.changeId } ?: return null
        if (plan.noticeOwner != command.changeId) return null
        val expected = command(plan.review)
        if (expected.copy(json = command.json) != command || mapper.readTree(expected.json) != mapper.readTree(command.json)) return null
        return plan
    }

    override fun prepare(attempt: Attempt): Boolean {
        if (!attempt.command.linked()) return true
        val plan = current(attempt.command) ?: return false
        return plan.noticeKey == attempt.key && verify.ready(attempt.command, plan.grantId, attempt.key, attempt.number > 0)
    }

    override fun eligible(command: Command) = !command.linked() || current(command) != null

    override fun reconcile(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) = apply(attempt, outcome, at)

    override fun apply(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        val command = attempt.command
        if (!command.linked() || outcome.status !in setOf("succeeded", "permanent-failure")) return
        val plan = access.prepared().singleOrNull { it.review.changeId == command.changeId } ?: return
        finish(plan.review, attempt.key, outcome.reason, at)
    }

    private fun finish(
        review: GrantReview,
        key: String,
        reason: String?,
        at: Instant,
    ) {
        val plan =
            access.prepared().singleOrNull {
                it.review == review && it.noticeKey == key && it.noticeOwner == review.changeId
            } ?: return
        val failure =
            when (plan.noticeStatus) {
                "succeeded" -> null
                "permanent-failure" -> reason ?: "permanent-failure"
                else -> return
            }
        val change = change(review) ?: return
        if (!change.finishNotice(review, plan.noticeId, failure, at)) return
        save(change, at)
        if (failure == null) {
            val request =
                StartCheckCommand(
                    change.property,
                    change.reservation,
                    "final",
                    noticeId = plan.noticeId,
                    assignmentVersion = review.version,
                )
            check(checks.start(request, at) is StartCheckResult.Started)
        }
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
