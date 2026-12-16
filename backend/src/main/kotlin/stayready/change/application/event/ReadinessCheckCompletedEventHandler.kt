package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.ApplyFinalCheckCommand
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler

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
