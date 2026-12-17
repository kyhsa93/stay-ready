package stayready.delivery.application.query

import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import java.time.Instant

fun interface PendingWebhookReadPort {
    fun pending(
        subscriber: Subscriber,
        now: Instant,
    ): List<Envelope>
}
