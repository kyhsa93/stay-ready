package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler
import stayready.readiness.application.command.CancelReservationCommand

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReservationCancellationEventHandler(
    private val commandBus: CommandBus,
) : EventHandler<CancellationDetectedEvent> {
    override fun handle(event: CancellationDetectedEvent) {
        commandBus.execute(CancelReservationCommand(event.property, event.reservation, event.version))
    }
}
