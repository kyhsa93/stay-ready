package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.event.OperationRecordedEvent
import stayready.platform.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecordOperationCommandHandler(
    private val ledger: OperationLedger,
    private val complete: CompleteOperationCommandHandler,
    private val tx: Transactions,
    private val clock: Clock,
    private val effects: List<OperationEffect> = emptyList(),
) {
    fun execute(command: RecordOperationCommand): Boolean =
        tx.write {
            val (attempt, outcome) = command
            val active = ledger.active(attempt.key) ?: return@write false
            if (active.number != attempt.number) return@write false
            val at = clock.instant()
            val accepted = complete.execute(CompleteOperationCommand(attempt.key, attempt.number, outcome, at))
            val event = OperationRecordedEvent(active, outcome, at, accepted)
            effects.forEach { it.handle(event) }
            accepted
        }
}
