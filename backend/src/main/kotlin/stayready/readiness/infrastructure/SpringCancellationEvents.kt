package stayready.readiness.infrastructure

import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.readiness.application.command.CancellationEvents

@Component
class SpringCancellationEvents(
    private val publisher: ApplicationEventPublisher,
) : CancellationEvents {
    override fun cancelled(event: ReservationCancelledEvent) = publisher.publishEvent(event)
}
