package stayready.change.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.delivery.application.ReservationCancelled
import java.sql.Timestamp

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelRoomChanges(
    private val jdbc: JdbcTemplate,
) {
    @EventListener
    fun cancel(event: ReservationCancelled) {
        jdbc.update(
            "UPDATE room_proposal p JOIN change_case c ON p.change_id=c.change_id " +
                "SET p.status='invalidated',p.invalidation_reason='reservation-cancelled' WHERE c.property_id=? AND c.reservation_id=? " +
                "AND c.stage NOT IN ('completed','cancelled') AND p.status='pending'",
            event.propertyId,
            event.reservationId,
        )
        jdbc.update(
            "UPDATE change_case SET stage='cancelled',blocked_reason=NULL,row_version=row_version+1,updated_at=? " +
                "WHERE property_id=? AND reservation_id=? AND stage NOT IN ('completed','cancelled')",
            Timestamp.from(event.occurredAt),
            event.propertyId,
            event.reservationId,
        )
    }
}
