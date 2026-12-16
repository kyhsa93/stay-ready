package stayready.dispatch.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.HistoricalWebhookEvent
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.support.ConfirmationMatcher
import stayready.platform.application.bus.EventHandler
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class HistoricalConfirmationEventHandler(
    private val confirmations: ConfirmationMatcher,
    private val ledger: OperationLedger,
    private val clock: Clock,
) : EventHandler<HistoricalWebhookEvent> {
    override fun handle(event: HistoricalWebhookEvent) {
        val (attempt, outcome) = confirmations.match(event.envelope) ?: return
        ledger.record(attempt.key, attempt.number, outcome, clock.instant())
    }
}
