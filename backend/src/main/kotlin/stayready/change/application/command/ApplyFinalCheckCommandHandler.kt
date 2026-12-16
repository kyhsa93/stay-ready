package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ApplyFinalCheckCommandHandler(
    private val state: FinalCheckState,
    private val changes: RoomChangeRepository,
    private val history: ReservationHistory,
    private val tx: Transactions,
) {
    fun execute(command: ApplyFinalCheckCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            if (!state.current(command)) return@withArrivalLock
            val query = RoomChangeFindQuery(command.property, command.reservation)
            for (change in changes.findRoomChanges(query)) {
                val applied =
                    change.applyFinalCheck(
                        command.assignment,
                        command.noticeId,
                        command.generation,
                        command.verdict,
                        command.reasons,
                        command.checkedAt,
                    )
                if (applied) changes.saveWithHistory(change, history, command.checkedAt)
            }
        }
    }
}
