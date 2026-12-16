package stayready.delivery.application.event

import stayready.platform.application.bus.Event

data class PendingOperationsCancelledEvent(
    val reservation: ReservationCancelledEvent,
    val operationKeys: List<String>,
    val reasonCode: String = "reservation-cancelled",
) : Event
