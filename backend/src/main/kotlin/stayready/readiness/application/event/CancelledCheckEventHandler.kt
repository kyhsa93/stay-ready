package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventBus
import stayready.platform.application.bus.EventHandler
import stayready.readiness.application.command.CloseProblemsCommand

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelledCheckEventHandler(
    private val commandBus: CommandBus,
    private val publisher: EventBus,
) : EventHandler<CheckCompletedEvent> {
    override fun handle(event: CheckCompletedEvent) {
        if (!event.cancelled) return
        val ticket = event.work.ticket
        val booking = requireNotNull(event.evidence.reservation).value
        require(booking.status == "cancelled" && booking.id == ticket.reservation)
        val cancelled = ReservationCancelledEvent(ticket.property, ticket.reservation, booking.reservationVersion, event.at)
        commandBus.execute(CloseProblemsCommand(ticket.property, ticket.reservation, event.at))
        publisher.publish(cancelled)
    }
}
