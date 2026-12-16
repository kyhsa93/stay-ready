package stayready.readiness.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.readiness.application.command.NoticeState
import stayready.readiness.application.support.GuestNoticeVerifier

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class StandaloneNoticeGuard(
    private val state: NoticeState,
    private val verifier: GuestNoticeVerifier,
) : DispatchGuard {
    private fun Command.standalone() = kind == "guest-notice" && changeId == null

    override fun eligible(command: Command) = !command.standalone() || !state.changing(command.property, command.reservation)

    override fun prepare(attempt: Attempt): Boolean {
        val command = attempt.command
        if (!command.standalone()) return true
        return verifier.ready(command, null, attempt.key, attempt.number > 0)
    }
}
