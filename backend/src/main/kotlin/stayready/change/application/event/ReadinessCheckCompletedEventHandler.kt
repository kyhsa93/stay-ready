package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.ApplyFinalCheckCommand
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReadinessCheckCompletedEventHandler(
    private val commandBus: CommandBus,
) : EventHandler<ReadinessCheckCompletedEvent> {
    override fun handle(event: ReadinessCheckCompletedEvent) {
        commandBus.execute(
            ApplyFinalCheckCommand(
                event.propertyId,
                event.reservationId,
                event.checkId,
                event.checkGeneration,
                event.assignmentVersion,
                event.noticeId,
                event.readiness,
                event.reasonCodes,
                event.checkedAt,
            ),
        )
    }
}
