package stayready.dispatch.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.command.CancelOperationsCommand
import stayready.dispatch.application.command.CancelOperationsCommandHandler
import stayready.dispatch.application.command.ClaimOperationCommand
import stayready.dispatch.application.command.ClaimOperationCommandHandler
import stayready.dispatch.application.command.CompleteOperationCommand
import stayready.dispatch.application.command.CompleteOperationCommandHandler
import stayready.dispatch.application.command.HandoffOperationCommand
import stayready.dispatch.application.command.HandoffOperationCommandHandler
import stayready.dispatch.application.command.ResubmitOperationCommand
import stayready.dispatch.application.command.ResubmitOperationCommandHandler
import stayready.dispatch.application.command.RetryOperationCommand
import stayready.dispatch.application.command.RetryOperationCommandHandler
import stayready.dispatch.application.command.ScheduleOperationCommand
import stayready.dispatch.application.command.ScheduleOperationCommandHandler
import stayready.dispatch.domain.OperationRepository
import stayready.platform.application.Transactions
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationCoordinator(
    private val operations: OperationRepository,
    private val tx: Transactions,
    internal val scheduleHandler: ScheduleOperationCommandHandler,
    internal val completeHandler: CompleteOperationCommandHandler,
    internal val cancelHandler: CancelOperationsCommandHandler,
    internal val retryHandler: RetryOperationCommandHandler,
    internal val handoffHandler: HandoffOperationCommandHandler,
    internal val resubmitHandler: ResubmitOperationCommandHandler,
    internal val claimHandler: ClaimOperationCommandHandler,
) : OperationLedger,
    OperationRecovery {
    override fun candidates() = operations.candidates()

    override fun active(key: String) =
        tx
            .write {
                listOfNotNull(
                    operations
                        .findOperationByKey(key)
                        ?.state
                        ?.takeIf { it.active }
                        ?.attempt(),
                )
            }.singleOrNull()

    override fun schedule(
        command: Command,
        now: Instant,
    ) = scheduleHandler.execute(ScheduleOperationCommand(command, now))

    override fun record(
        key: String,
        number: Long,
        outcome: Outcome,
        now: Instant,
    ) = completeHandler.execute(CompleteOperationCommand(key, number, outcome, now))

    override fun cancelScheduled(
        property: String,
        reservation: String,
        now: Instant,
    ) = cancelHandler.execute(CancelOperationsCommand(property, reservation, now))

    override fun retry(
        key: String,
        now: Instant,
    ) = retryHandler.execute(RetryOperationCommand(key, now))

    override fun handoff(
        key: String,
        now: Instant,
        eligible: (Command) -> Boolean,
    ) = handoffHandler.execute(HandoffOperationCommand(key, now, eligible))

    override fun resubmit(
        work: DispatchWork,
        now: Instant,
        eligible: (Command) -> Boolean,
    ) = resubmitHandler.execute(ResubmitOperationCommand(work, now, eligible))

    override fun claim(
        key: String,
        prepare: (Attempt) -> Boolean,
        currentTime: () -> Instant,
        eligible: (Command) -> Boolean,
    ) = claimHandler.execute(ClaimOperationCommand(key, prepare, currentTime, eligible))
}
