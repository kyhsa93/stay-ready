package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.platform.application.Transactions
import stayready.platform.application.bus.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
) : CommandHandler<CancelRoomChangesCommand, Unit> {
    override fun execute(command: CancelRoomChangesCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            for (change in changes.findRoomChanges(command.property, command.reservation)) {
                if (change.cancel(command.at)) changes.saveRoomChange(change)
            }
        }
    }
}
