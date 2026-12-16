package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.Outcome
import stayready.platform.application.fieldText
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleRecheckService(
    private val checks: CheckStore,
    private val mapper: JsonMapper,
) : OperationEffect {
    override fun apply(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        if (outcome.status != "succeeded") return
        val command = attempt.command
        val request =
            if (command.kind == "guest-notice") {
                if (command.changeId != null) return
                val notice = mapper.readTree(requireNotNull(outcome.resultJson)).fieldText("noticeId")
                StartCheckCommand(command.property, command.reservation, "final", noticeId = notice, assignmentVersion = command.basis)
            } else {
                StartCheckCommand(command.property, command.reservation, "event")
            }
        checks.start(request, at)
    }
}
