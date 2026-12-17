package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.request
import stayready.dispatch.domain.OperationRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RefreshOperationCommandHandler(
    private val operations: OperationRepository,
    private val tx: Transactions,
) : CommandHandler<RefreshOperationCommand, Boolean> {
    override fun execute(command: RefreshOperationCommand) =
        tx.write {
            val operation = operations.findOperationByKey(command.key) ?: return@write false
            val same = operations.samePayload(command.key, command.request.json)
            if (!operation.refresh(command.request.request(), same, command.now)) return@write false
            operations.saveOperation(operation)
            true
        }
}
