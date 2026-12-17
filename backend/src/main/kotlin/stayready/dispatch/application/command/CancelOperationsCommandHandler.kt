package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.domain.OperationRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelOperationsCommandHandler(
    private val operations: OperationRepository,
    private val arrivalLock: ArrivalLock,
) : CommandHandler<CancelOperationsCommand, Int> {
    override fun execute(command: CancelOperationsCommand): Int =
        arrivalLock.withArrivalLock(command.property, command.reservation) {
            operations.findScheduledOperations(command.property, command.reservation).count { operation ->
                if (!operation.cancel(command.now)) return@count false
                operations.saveOperation(operation)
                true
            }
        } ?: 0
}
