package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.Outcome
import stayready.platform.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecordOperationService(
    private val ledger: OperationLedger,
    private val tx: Transactions,
    private val clock: Clock,
    private val effects: List<OperationEffect> = emptyList(),
) {
    fun accept(
        attempt: Attempt,
        outcome: Outcome,
    ): Boolean =
        tx.write {
            val active = ledger.active(attempt.key) ?: return@write false
            if (active.number != attempt.number) return@write false
            val at = clock.instant()
            if (!ledger.record(attempt.key, attempt.number, outcome, at)) {
                effects.forEach { it.reconcile(active, outcome, at) }
                return@write false
            }
            effects.forEach { it.apply(active, outcome, at) }
            true
        }
}
