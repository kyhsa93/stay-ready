package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CreateRoomChangeCommandHandler(
    private val eligibility: ChangeIntakeState,
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
    private val clock: Clock,
) : CommandHandler<CreateRoomChangeCommand, Unit> {
    override fun execute(command: CreateRoomChangeCommand) {
        arrivalLock.withArrivalLock(command.property, command.reservation) {
            val now = clock.instant()
            if (changes.existsRoomChangeByProblemId(command.property, command.reservation, command.problemId) ||
                !eligibility.current(command, now)
            ) {
                return@withArrivalLock
            }
            val change = RoomChange.create(command.property, command.reservation, command.problemId, command.room, now, command.reason)
            changes.saveRoomChange(change)
        }
    }
}
