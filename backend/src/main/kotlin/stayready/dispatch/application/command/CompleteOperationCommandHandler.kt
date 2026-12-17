package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.domain.OperationRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CompleteOperationCommandHandler(
    private val operations: OperationRepository,
    private val tx: Transactions,
) : CommandHandler<CompleteOperationCommand, Boolean> {
    override fun execute(command: CompleteOperationCommand): Boolean =
        tx.write {
            val operation = operations.findOperationByKey(command.key) ?: return@write false
            val result = command.outcome
            val accepted =
                operation.record(command.number, result.status, result.resultJson, result.reason, command.now) ?: return@write false
            operations.saveOperation(operation)
            accepted
        }
}
