package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.domain.OperationRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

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
