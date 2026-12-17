package stayready.delivery.application.query

import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import java.time.Instant

interface PendingWebhookReadPort {
    fun pending(
        subscriber: Subscriber,
        now: Instant,
        after: Envelope? = null,
    ): List<Envelope>
}
