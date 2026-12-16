package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.delivery.application.PendingOperationsCancelled
import java.sql.Timestamp

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancellationHistory(
    private val jdbc: JdbcTemplate,
) {
    @EventListener
    fun record(event: PendingOperationsCancelled) {
        val reservation = event.reservation
        for (key in event.operationKeys) {
            jdbc.update(
                "INSERT INTO reservation_history(property_id,reservation_id,change_id,operation_key,occurred_at,kind,result,reason) " +
                    "SELECT property_id,reservation_id,change_id,operation_key,?,'cancelled','cancelled',? FROM operation " +
                    "WHERE operation_key=? AND property_id=? AND reservation_id=?",
                Timestamp.from(reservation.occurredAt),
                event.reasonCode,
                key,
                reservation.propertyId,
                reservation.reservationId,
            )
        }
    }
}
