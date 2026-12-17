package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesCommandHandler(
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
) : CommandHandler<CancelRoomChangesCommand, Unit> {
    override fun execute(command: CancelRoomChangesCommand) {
        arrivalLock.withArrivalLock(command.property, command.reservation) {
            for (change in changes.findRoomChanges(command.property, command.reservation)) {
                if (change.cancel(command.at)) changes.saveRoomChange(change)
            }
        }
    }
}
