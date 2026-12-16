package stayready.delivery.application

import stayready.delivery.application.event.HistoricalWebhookEvent
import java.time.Instant
import java.time.LocalDate

interface ExternalInbox {
    fun pending(subscriber: Subscriber): List<Envelope>

    fun consume(
        subscriber: Subscriber,
        event: Envelope,
        now: Instant,
        apply: (LocalDate) -> Unit,
    ): Boolean
}

fun interface HistoricalWebhook {
    fun handle(event: HistoricalWebhookEvent)
}
