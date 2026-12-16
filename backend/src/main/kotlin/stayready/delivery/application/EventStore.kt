package stayready.delivery.application

import java.time.Instant

data class Envelope(
    val producer: String,
    val eventId: String,
    val propertyId: String,
    val eventType: String,
    val json: String,
)

enum class Receipt { ACCEPTED, REPLAY, CONFLICT }

enum class Subscriber(
    val id: String,
) {
    READINESS("readiness"),
    ROOM_CHANGE("room-change"),
}

interface EventStore {
    fun publish(
        event: Envelope,
        now: Instant,
        change: () -> Unit,
    )

    fun receive(
        event: Envelope,
        now: Instant,
    ): Receipt

    fun relayNext(now: Instant): Boolean

    fun consumeReadiness(
        eventType: String,
        now: Instant,
        apply: (Envelope) -> Unit,
    ): Boolean

    fun consumeNext(
        subscriber: Subscriber,
        now: Instant,
        apply: (Envelope) -> Unit,
    ): Boolean
}
