package stayready.delivery.application.event

import stayready.shared.cqrs.application.Event
import java.time.Instant

data class RoomWebhookReceivedEvent(
    val propertyId: String,
    val eventId: String,
    val receivedAt: Instant,
) : Event
