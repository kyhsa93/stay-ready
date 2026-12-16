package stayready.delivery.application

import java.time.Instant

data class ReservationCancelled(
    val propertyId: String,
    val reservationId: String,
    val reservationVersion: Long,
    val occurredAt: Instant,
)

data class PendingOperationsCancelled(
    val reservation: ReservationCancelled,
    val operationKeys: List<String>,
    val reasonCode: String = "reservation-cancelled",
)
