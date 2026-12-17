package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.readiness.application.command.StartCheckCommand
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.http.application.fieldText
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleRecheckEventHandler(
    private val commandBus: CommandBus,
    private val mapper: JsonMapper,
) : EventHandler<OperationRecordedEvent> {
    override fun handle(event: OperationRecordedEvent) {
        val (attempt, outcome, at) = event
        if (!event.accepted) return
        if (outcome.status != "succeeded") return
        val command = attempt.command
        if (command.kind == "guest-notice") {
            if (command.changeId != null) return
            val notice = mapper.readTree(requireNotNull(outcome.resultJson)).fieldText("noticeId")
            commandBus
                .execute(
                    StartCheckCommand(
                        command.property,
                        command.reservation,
                        "final",
                        noticeId = notice,
                        assignmentVersion = command.basis,
                        requestedAt = at,
                    ),
                )
        } else {
            commandBus.execute(StartCheckCommand(command.property, command.reservation, "event", requestedAt = at))
        }
    }
}
