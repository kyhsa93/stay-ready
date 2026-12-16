package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.PendingOperationsCancelled
import stayready.delivery.application.ReservationCancelled
import stayready.delivery.application.ReservationHistory

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancellationHistory(
    private val jdbc: JdbcTemplate,
    private val history: ReservationHistory,
) {
    @EventListener
    fun excluded(event: ReservationCancelled) {
        history.record(HistoryEntry(event.propertyId, event.reservationId, event.occurredAt, "reservation", "cancelled"))
    }

    @EventListener
    fun record(event: PendingOperationsCancelled) {
        val reservation = event.reservation
        for (key in event.operationKeys) {
            val change =
                jdbc
                    .queryForList(
                        "SELECT change_id FROM operation WHERE operation_key=? AND property_id=? AND reservation_id=? FOR UPDATE",
                        String::class.java,
                        key,
                        reservation.propertyId,
                        reservation.reservationId,
                    ).single()
            history.record(
                HistoryEntry(
                    reservation.propertyId,
                    reservation.reservationId,
                    reservation.occurredAt,
                    "cancelled",
                    "cancelled",
                    event.reasonCode,
                    change,
                    key,
                ),
            )
        }
    }
}
