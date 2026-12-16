package stayready.delivery.application.event

data class PendingOperationsCancelledEvent(
    val reservation: ReservationCancelledEvent,
    val operationKeys: List<String>,
    val reasonCode: String = "reservation-cancelled",
)
