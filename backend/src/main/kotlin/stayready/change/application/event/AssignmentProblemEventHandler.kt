package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.CreateRoomChangeCommand
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentProblemEventHandler(
    private val commandBus: CommandBus,
) : EventHandler<AssignmentProblemIdentifiedEvent> {
    override fun handle(event: AssignmentProblemIdentifiedEvent) {
        commandBus.execute(
            CreateRoomChangeCommand(
                event.propertyId,
                event.reservationId,
                event.reservationVersion,
                event.problemId,
                event.roomId,
                event.reasonCode,
            ),
        )
    }
}
