package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantReview
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.Outcome
import stayready.dispatch.application.command.BuildGuestNoticeService
import stayready.readiness.application.command.VerifyGuestNoticeService
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class DispatchChangeNoticeService(
    private val schedule: ScheduleChangeNoticeService,
    private val finish: FinishChangeNoticeService,
    private val access: AccessPreparationState,
    private val commands: BuildGuestNoticeService,
    private val verify: VerifyGuestNoticeService,
    private val mapper: JsonMapper,
) : DispatchGuard,
    OperationEffect {
    fun runNext() = access.prepared().any { schedule.execute(ScheduleChangeNoticeCommand(it)) }

    private fun command(review: GrantReview) =
        with(review) {
            commands.create(property, reservation, version, room, changeId, generation)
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
        finish.execute(FinishChangeNoticeCommand(plan.review, attempt.key, outcome.reason, at))
    }
}
