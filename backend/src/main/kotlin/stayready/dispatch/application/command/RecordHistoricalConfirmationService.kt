package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.HistoricalWebhook
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.query.MatchConfirmationService
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecordHistoricalConfirmationService(
    private val confirmations: MatchConfirmationService,
    private val ledger: OperationLedger,
    private val clock: Clock,
) : HistoricalWebhook {
    override fun record(event: Envelope) {
        val (attempt, outcome) = confirmations.match(event) ?: return
        ledger.record(attempt.key, attempt.number, outcome, clock.instant())
    }
}
