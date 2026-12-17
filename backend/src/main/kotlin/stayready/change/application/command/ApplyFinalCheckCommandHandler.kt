package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ApplyFinalCheckCommandHandler(
    private val state: FinalCheckState,
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
) : CommandHandler<ApplyFinalCheckCommand, Unit> {
    override fun execute(command: ApplyFinalCheckCommand) {
        tx.withArrivalLock(command.property, command.reservation) {
            if (!state.current(command)) return@withArrivalLock
            for (change in changes.findRoomChanges(command.property, command.reservation)) {
                val applied =
                    change.applyFinalCheck(
                        command.assignment,
                        command.noticeId,
                        command.generation,
                        command.verdict,
                        command.reasons,
                        command.checkedAt,
                    )
                if (applied) changes.saveRoomChange(change)
            }
        }
    }
}
