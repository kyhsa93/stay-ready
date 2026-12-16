package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.AssignmentResult
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ResolveAssignmentCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
    private val history: ReservationHistory,
) {
    fun execute(command: ResolveAssignmentCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            val query = RoomChangeFindQuery(command.property, command.reservation, changeId = command.changeId)
            val change = changes.findRoomChanges(query).singleOrNull() ?: return@withArrivalLock
            val result = command.result
            if (!change.resolveAssignment(command.proposalId, result, command.at)) return@withArrivalLock
            changes.saveRoomChange(change)
            val conflict = result == AssignmentResult.Conflict
            val kind = if (conflict) "room-proposal" else "room-change"
            val state = if (conflict) "superseded" else change.stage.code
            history
                .record(
                    HistoryEntry(
                        change.property,
                        change.reservation,
                        command.at,
                        kind,
                        state,
                        change.blockedReason ?: command.reason,
                        change.id,
                        command.operationKey,
                    ),
                )
        }
    }
}
