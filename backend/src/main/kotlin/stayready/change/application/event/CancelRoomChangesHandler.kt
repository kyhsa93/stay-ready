package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.event.ReservationCancelledEvent

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChangesHandler(
    private val changes: RoomChangeRepository,
) {
    @Order(1)
    @EventListener
    fun cancel(event: ReservationCancelledEvent) {
        val query = RoomChangeFindQuery(event.propertyId, event.reservationId)
        for (change in changes.findRoomChanges(query)) {
            if (!change.cancel(event.occurredAt)) continue
            changes.saveRoomChange(change)
        }
    }
}
