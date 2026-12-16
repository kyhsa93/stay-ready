package stayready.readiness.application.command

import stayready.delivery.application.event.ReservationCancelledEvent

fun interface CancellationEvents {
    fun cancelled(event: ReservationCancelledEvent)
}
