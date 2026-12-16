package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.change.application.command.CancelRoomChangesCommand
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler

@Order(1)
@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesEventHandler(
    private val commandBus: CommandBus,
) : EventHandler<ReservationCancelledEvent> {
    override fun handle(event: ReservationCancelledEvent) {
        commandBus.execute(CancelRoomChangesCommand(event.propertyId, event.reservationId, event.occurredAt))
    }
}
