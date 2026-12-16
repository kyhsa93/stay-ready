package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.platform.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
) {
    fun execute(command: CancelRoomChangesCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            val query = RoomChangeFindQuery(command.property, command.reservation)
            for (change in changes.findRoomChanges(query)) {
                if (change.cancel(command.at)) changes.saveRoomChange(change)
            }
        }
    }
}
