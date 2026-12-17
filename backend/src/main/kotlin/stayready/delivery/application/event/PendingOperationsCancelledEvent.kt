package stayready.delivery.application.event

import stayready.shared.cqrs.application.Event

data class PendingOperationsCancelledEvent(
    val reservation: ReservationCancelledEvent,
    val operationKeys: List<String>,
    val reasonCode: String = "reservation-cancelled",
) : Event
