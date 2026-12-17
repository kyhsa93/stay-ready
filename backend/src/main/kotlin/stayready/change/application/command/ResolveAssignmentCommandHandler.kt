package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.AssignmentResult
import stayready.change.domain.RoomChangeRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ResolveAssignmentCommandHandler(
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
) : CommandHandler<ResolveAssignmentCommand, Unit> {
    override fun execute(command: ResolveAssignmentCommand) {
        arrivalLock.withArrivalLock(command.property, command.reservation) {
            val change = changes.findRoomChangeById(command.property, command.reservation, command.changeId) ?: return@withArrivalLock
            val result = command.result
            val resolved = change.resolveAssignment(command.proposalId, result, command.at, command.operationKey, command.reason)
            if (!resolved) return@withArrivalLock
            changes.saveRoomChange(change)
        }
    }
}
