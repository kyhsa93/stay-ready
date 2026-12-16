package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.domain.OperationRepository
import stayready.platform.application.Transactions
import stayready.platform.application.bus.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RetryOperationCommandHandler(
    private val operations: OperationRepository,
    private val tx: Transactions,
) : CommandHandler<RetryOperationCommand, Boolean> {
    override fun execute(command: RetryOperationCommand): Boolean =
        tx.write {
            val operation = operations.findOperationByKey(command.key) ?: return@write false
            if (!operation.retry(command.now)) return@write false
            operations.saveOperation(operation)
            true
        }
}
