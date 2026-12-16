package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.change.application.command.CancelRoomChangesCommand
import stayready.change.application.command.CancelRoomChangesService
import stayready.delivery.application.event.ReservationCancelledEvent

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesHandler(
    private val cancelChanges: CancelRoomChangesService,
) {
    @Order(1)
    @EventListener
    fun cancel(event: ReservationCancelledEvent) {
        cancelChanges.execute(CancelRoomChangesCommand(event.propertyId, event.reservationId, event.occurredAt))
    }
}
