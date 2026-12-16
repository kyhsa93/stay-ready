package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.readiness.application.command.CancellationEffect
import stayready.readiness.application.command.CancellationEvents
import stayready.readiness.application.command.CancellationStore

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelledCheckEventHandler(
    private val store: CancellationStore,
    private val publisher: CancellationEvents,
) : CancellationEffect {
    override fun handle(event: CheckCompletedEvent) {
        val ticket = event.work.ticket
        val booking = requireNotNull(event.evidence.reservation).value
        require(booking.status == "cancelled" && booking.id == ticket.reservation)
        val cancelled = ReservationCancelledEvent(ticket.property, ticket.reservation, booking.reservationVersion, event.at)
        store.closeProblems(cancelled)
        publisher.cancelled(cancelled)
    }
}
