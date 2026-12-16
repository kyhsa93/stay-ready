package stayready
import org.springframework.context.ApplicationEventPublisher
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
import stayready.platform.application.Transactions

internal fun operationLedger(
    jdbc: JdbcTemplate,
    tx: Transactions,
    events: ApplicationEventPublisher,
): OperationCoordinator {
    val operations = OperationRepositoryImpl(jdbc, events)
    return OperationCoordinator(
        operations,
        tx,
        ScheduleOperationCommandHandler(operations, tx, RefreshOperationCommandHandler(operations, tx)),
        CompleteOperationCommandHandler(operations, tx),
        CancelOperationsCommandHandler(operations, tx),
        RetryOperationCommandHandler(operations, tx),
        HandoffOperationCommandHandler(operations, tx),
        ResubmitOperationCommandHandler(operations, tx),
        ClaimOperationCommandHandler(operations, tx),
    )
}
