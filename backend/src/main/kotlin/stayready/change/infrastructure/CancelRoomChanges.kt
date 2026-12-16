package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.ReservationCancelled

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChanges(
    private val jdbc: JdbcTemplate,
    private val changes: RoomChangeRepository,
) {
    @EventListener
    fun cancel(event: ReservationCancelled) {
        val query = RoomChangeFindQuery(event.propertyId, event.reservationId)
        for (change in changes.findRoomChanges(query)) {
            if (!change.cancel(event.occurredAt)) continue
            jdbc.update(
                "UPDATE room_proposal SET status='invalidated',invalidation_reason='reservation-cancelled' WHERE change_id=? AND status='pending'",
                change.id,
            )
            changes.saveRoomChange(change)
        }
    }
}
