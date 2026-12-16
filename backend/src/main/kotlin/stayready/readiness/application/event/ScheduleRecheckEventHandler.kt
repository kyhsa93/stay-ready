package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.platform.application.fieldText
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckCommandHandler
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleRecheckEventHandler(
    private val checks: StartCheckCommandHandler,
    private val mapper: JsonMapper,
) : OperationEffect {
    override fun handle(event: OperationRecordedEvent) {
        val (attempt, outcome, at) = event
        if (!event.accepted) return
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
        checks.execute(request.copy(requestedAt = at))
    }
}
