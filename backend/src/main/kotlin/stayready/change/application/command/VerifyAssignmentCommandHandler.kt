package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class VerifyAssignmentCommandHandler(
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
    private val assignments: AssignmentState,
) : CommandHandler<VerifyAssignmentCommand, Unit> {
    override fun execute(command: VerifyAssignmentCommand) {
        arrivalLock.withArrivalLock(command.property, command.reservation) {
            for (change in changes.findRoomChanges(command.property, command.reservation)) {
                val proposal = change.proposals.singleOrNull { it.status == "approved" } ?: continue
                val current = assignments.approved(change.property, change.reservation, change.id, proposal.id) ?: continue
                if (!change.checkAssignment(current, command.at)) continue
                changes.saveRoomChange(change)
            }
        }
    }
}
