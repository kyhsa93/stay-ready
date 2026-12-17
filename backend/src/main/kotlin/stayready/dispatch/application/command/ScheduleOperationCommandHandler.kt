package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.request
import stayready.dispatch.domain.Operation
import stayready.dispatch.domain.OperationRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleOperationCommandHandler(
    private val operations: OperationRepository,
    private val arrivalLock: ArrivalLock,
    private val commandBus: CommandBus,
) : CommandHandler<ScheduleOperationCommand, String?> {
    override fun execute(command: ScheduleOperationCommand): String? =
        with(command.request) {
            arrivalLock
                .withArrivalLock(property, reservation) {
                    val previous = operations.findOperationKey(property, reservation, kind, basis, target)
                    if (previous != null) {
                        commandBus.execute(RefreshOperationCommand(previous, command.request, command.now))
                        return@withArrivalLock listOf(previous)
                    }
                    val arrival = operations.lockBasis(property, reservation) ?: return@withArrivalLock emptyList()
                    val operation = Operation.create(command.request.request(), arrival, command.now) ?: return@withArrivalLock emptyList()
                    operations.saveOperation(operation)
                    listOf(operation.state.key)
                }?.singleOrNull()
        }
}
