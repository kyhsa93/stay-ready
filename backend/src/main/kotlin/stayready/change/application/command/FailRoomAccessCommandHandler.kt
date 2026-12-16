package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class FailRoomAccessCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
    private val history: ReservationHistory,
) {
    fun execute(command: FailRoomAccessCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            val query = RoomChangeFindQuery(command.property, command.reservation, changeId = command.changeId)
            val change = changes.findRoomChanges(query).singleOrNull() ?: return@withArrivalLock
            if (change.failAccess(command.version, command.room, command.reason, command.at)) {
                changes
                    .saveWithHistory(change, history, command.at)
            }
        }
    }
}
