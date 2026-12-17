package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.attempt
import stayready.dispatch.application.request
import stayready.dispatch.application.toCommand
import stayready.dispatch.domain.OperationRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class HandoffOperationCommandHandler(
    private val operations: OperationRepository,
    private val tx: Transactions,
) : CommandHandler<HandoffOperationCommand, Attempt?> {
    override fun execute(command: HandoffOperationCommand): Attempt? {
        check(!TransactionSynchronizationManager.isActualTransactionActive())
        return tx
            .write {
                val operation = operations.findOperationByKey(command.key) ?: return@write emptyList<Attempt>()
                val allowed = operation.handoff(command.now) { command.eligible(operation.state.request.toCommand()) }
                operations.saveOperation(operation)
                listOfNotNull(operation.state.attempt().takeIf { allowed })
            }.singleOrNull()
    }
}
