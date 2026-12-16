package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.CreateRoomChangeCommand
import stayready.change.application.command.CreateRoomChangeCommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentProblemEventHandler(
    private val create: CreateRoomChangeCommandHandler,
) {
    fun handle(event: AssignmentProblemIdentifiedEvent) {
        create.execute(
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
