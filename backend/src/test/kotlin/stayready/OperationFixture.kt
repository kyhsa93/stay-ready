package stayready

import org.springframework.jdbc.core.JdbcTemplate
import stayready.dispatch.application.OperationCoordinator
import stayready.dispatch.application.command.CancelOperationsCommandHandler
import stayready.dispatch.application.command.ClaimOperationCommandHandler
import stayready.dispatch.application.command.CompleteOperationCommandHandler
import stayready.dispatch.application.command.HandoffOperationCommandHandler
import stayready.dispatch.application.command.RefreshOperationCommandHandler
import stayready.dispatch.application.command.ResubmitOperationCommandHandler
import stayready.dispatch.application.command.RetryOperationCommandHandler
import stayready.dispatch.application.command.ScheduleOperationCommandHandler
import stayready.dispatch.infrastructure.persistence.OperationRepositoryImpl
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventBus
import stayready.shared.transaction.application.Transactions

internal fun operationLedger(
    jdbc: JdbcTemplate,
    tx: Transactions,
    events: EventBus,
): OperationFixture {
    val operations = OperationRepositoryImpl(jdbc, events)
    val commands =
        commandBusOf(
            ScheduleOperationCommandHandler(
                operations,
                JdbcArrivalLock(jdbc, tx),
                commandBusOf(RefreshOperationCommandHandler(operations, tx)),
            ),
            CompleteOperationCommandHandler(operations, tx),
            CancelOperationsCommandHandler(operations, JdbcArrivalLock(jdbc, tx)),
            RetryOperationCommandHandler(operations, tx),
            HandoffOperationCommandHandler(operations, tx),
            ResubmitOperationCommandHandler(operations, tx),
            ClaimOperationCommandHandler(operations, tx),
        )
    return OperationFixture(OperationCoordinator(operations, tx, commands), commands)
}

internal class OperationFixture(
    coordinator: OperationCoordinator,
    val bus: CommandBus,
) : stayready.dispatch.application.OperationLedger by coordinator,
    stayready.dispatch.application.OperationRecovery by coordinator
