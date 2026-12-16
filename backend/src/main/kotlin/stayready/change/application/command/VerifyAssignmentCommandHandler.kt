package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class VerifyAssignmentCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
    private val history: ReservationHistory,
    private val assignments: AssignmentState,
) {
    fun execute(command: VerifyAssignmentCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            val query = RoomChangeFindQuery(command.property, command.reservation)
            for (change in changes.findRoomChanges(query)) {
                val proposal = change.proposals.singleOrNull { it.status == "approved" } ?: continue
                val current = assignments.approved(change.property, change.reservation, change.id, proposal.id) ?: continue
                if (!change.checkAssignment(current, command.at)) continue
                changes.saveWithHistory(change, history, command.at)
            }
        }
    }
}
