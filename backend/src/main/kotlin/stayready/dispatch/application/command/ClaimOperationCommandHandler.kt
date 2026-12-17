package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import stayready.dispatch.application.DispatchWork
import stayready.dispatch.application.attempt
import stayready.dispatch.application.request
import stayready.dispatch.application.toCommand
import stayready.dispatch.domain.OperationRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ClaimOperationCommandHandler(
    private val operations: OperationRepository,
    private val tx: Transactions,
) : CommandHandler<ClaimOperationCommand, DispatchWork?> {
    override fun execute(command: ClaimOperationCommand): DispatchWork? {
        check(!TransactionSynchronizationManager.isActualTransactionActive())
        val original = tx.write { listOfNotNull(operations.findOperationByKey(command.key)) }.singleOrNull() ?: return null
        if (!original.state.due(command.currentTime())) return null
        original.state.preparationNumber?.let { number ->
            if (!command.prepare(original.state.attempt().copy(number = number))) return null
        }
        return tx
            .write {
                val operation = operations.findOperationByKey(command.key) ?: return@write emptyList<DispatchWork>()
                val claimed = operation.claim(original, command.currentTime()) { command.eligible(operation.state.request.toCommand()) }
                operations.saveOperation(operation)
                if (!claimed) return@write emptyList()
                listOf(DispatchWork(operation.state.attempt(), original.state.active, operation.state.updated))
            }.singleOrNull()
    }
}
