package stayready.delivery.application.event

import stayready.platform.application.bus.Event
import java.time.Instant

data class ReservationCancelledEvent(
    val propertyId: String,
    val reservationId: String,
    val reservationVersion: Long,
    val occurredAt: Instant,
) : Event
