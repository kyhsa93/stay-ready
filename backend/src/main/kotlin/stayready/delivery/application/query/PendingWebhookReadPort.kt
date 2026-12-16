package stayready.delivery.application.query

import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber

fun interface PendingWebhookReadPort {
    fun pending(subscriber: Subscriber): List<Envelope>
}
