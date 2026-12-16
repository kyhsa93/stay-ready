package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CreateRoomChangeCommandHandler(
    private val eligibility: ChangeIntakeState,
    private val changes: RoomChangeRepository,
    private val history: ReservationHistory,
    private val tx: Transactions,
    private val clock: Clock,
) {
    fun execute(command: CreateRoomChangeCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            val now = clock.instant()
            val query = RoomChangeFindQuery(command.property, command.reservation, command.problemId)
            if (changes.findRoomChanges(query).isNotEmpty() || !eligibility.current(command, now)) return@withArrivalLock
            val change = RoomChange.create(command.property, command.reservation, command.problemId, command.room, now)
            changes.saveRoomChange(change)
            history
                .record(
                    HistoryEntry(change.property, change.reservation, now, "room-change", change.stage.code, command.reason, change.id),
                )
        }
    }
}
