package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.cqrs.application.EventBus
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecordOperationCommandHandler(
    private val ledger: OperationLedger,
    private val commandBus: CommandBus,
    private val tx: Transactions,
    private val clock: Clock,
    private val eventBus: EventBus,
) : CommandHandler<RecordOperationCommand, Boolean> {
    override fun execute(command: RecordOperationCommand): Boolean =
        tx.write {
            val (attempt, outcome) = command
            val active = ledger.active(attempt.key) ?: return@write false
            if (active.number != attempt.number) return@write false
            val at = clock.instant()
            val accepted = commandBus.execute(CompleteOperationCommand(attempt.key, attempt.number, outcome, at))
            val event = OperationRecordedEvent(active, outcome, at, accepted)
            eventBus.publish(event)
            accepted
        }
}
