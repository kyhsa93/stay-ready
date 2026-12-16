package stayready.readiness.application.command

import stayready.delivery.application.event.ReservationCancelledEvent

interface CancellationStore {
    fun exclude(event: ReservationCancelledEvent): Boolean

    fun closeProblems(event: ReservationCancelledEvent)
}
