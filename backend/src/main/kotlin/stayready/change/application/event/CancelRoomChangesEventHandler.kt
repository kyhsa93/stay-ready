package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.change.application.command.CancelRoomChangesCommand
import stayready.change.application.command.CancelRoomChangesCommandHandler
import stayready.delivery.application.event.ReservationCancelledEvent

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesEventHandler(
    private val cancelChanges: CancelRoomChangesCommandHandler,
) {
    @Order(1)
    @EventListener
    fun handle(event: ReservationCancelledEvent) {
        cancelChanges.execute(CancelRoomChangesCommand(event.propertyId, event.reservationId, event.occurredAt))
    }
}
