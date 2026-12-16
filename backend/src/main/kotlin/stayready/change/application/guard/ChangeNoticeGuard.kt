package stayready.change.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.command.PreparedAccess
import stayready.change.domain.GrantReview
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.support.GuestNoticeFactory
import stayready.readiness.application.support.GuestNoticeVerifier
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ChangeNoticeGuard(
    private val access: AccessPreparationState,
    private val commands: GuestNoticeFactory,
    private val verify: GuestNoticeVerifier,
    private val mapper: JsonMapper,
) : DispatchGuard {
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
}
