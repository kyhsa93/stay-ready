package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.domain.OperationRepository
import stayready.platform.application.Transactions
import stayready.platform.application.bus.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelOperationsCommandHandler(
    private val operations: OperationRepository,
    private val tx: Transactions,
) : CommandHandler<CancelOperationsCommand, Int> {
    override fun execute(command: CancelOperationsCommand): Int =
        tx.withArrivalLock(command.property, command.reservation) {
            operations.findScheduledOperations(command.property, command.reservation).count { operation ->
                if (!operation.cancel(command.now)) return@count false
                operations.saveOperation(operation)
                true
            }
        } ?: 0
}
