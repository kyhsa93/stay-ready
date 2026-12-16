package stayready.readiness.infrastructure

import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import stayready.delivery.application.ReservationCancelled
import stayready.readiness.application.command.CancellationEvents

@Component
class SpringCancellationEvents(
    private val publisher: ApplicationEventPublisher,
) : CancellationEvents {
    override fun cancelled(event: ReservationCancelled) = publisher.publishEvent(event)
}
