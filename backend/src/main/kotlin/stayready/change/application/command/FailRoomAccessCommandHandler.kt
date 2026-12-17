package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class FailRoomAccessCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
) : CommandHandler<FailRoomAccessCommand, Unit> {
    override fun execute(command: FailRoomAccessCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            val change = changes.findRoomChangeById(command.property, command.reservation, command.changeId) ?: return@withArrivalLock
            if (change.failAccess(command.version, command.room, command.reason, command.at)) {
                changes.saveRoomChange(change)
            }
        }
    }
}
