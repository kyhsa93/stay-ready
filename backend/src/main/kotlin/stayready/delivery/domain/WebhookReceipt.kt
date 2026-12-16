package stayready.delivery.domain

import java.time.Instant

enum class Receipt { ACCEPTED, REPLAY, CONFLICT }

data class StoredWebhook(
    val propertyId: String,
    val eventType: String,
    val samePayload: Boolean,
)

class WebhookReceipt private constructor(
    val producer: String,
    val eventId: String,
    val propertyId: String,
    val eventType: String,
    val json: String,
    val receivedAt: Instant,
    val decision: Receipt,
) {
    companion object {
        fun receive(
            producer: String,
            eventId: String,
            propertyId: String,
            eventType: String,
            json: String,
            receivedAt: Instant,
            previous: StoredWebhook?,
        ): WebhookReceipt {
            require(listOf(producer, eventId, propertyId, eventType, json).none { it.isBlank() })
            val decision =
                when {
                    previous == null -> Receipt.ACCEPTED
                    previous.propertyId == propertyId && previous.eventType == eventType && previous.samePayload -> Receipt.REPLAY
                    else -> Receipt.CONFLICT
                }
            return WebhookReceipt(producer, eventId, propertyId, eventType, json, receivedAt, decision)
        }
    }
}
