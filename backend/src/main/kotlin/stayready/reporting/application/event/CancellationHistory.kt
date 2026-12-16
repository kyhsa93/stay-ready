package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.PendingOperationsCancelled
import stayready.delivery.application.ReservationCancelled
import stayready.delivery.application.ReservationHistory
import stayready.reporting.application.query.CancelledOperations

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancellationHistory(
    private val cancelled: CancelledOperations,
    private val history: ReservationHistory,
) {
    @Order(3)
    @EventListener
    fun excluded(event: ReservationCancelled) {
        history.record(HistoryEntry(event.propertyId, event.reservationId, event.occurredAt, "reservation", "cancelled"))
    }

    @Order(3)
    @EventListener
    fun record(event: PendingOperationsCancelled) {
        val reservation = event.reservation
        for (key in event.operationKeys) {
            history.record(
                HistoryEntry(
                    reservation.propertyId,
                    reservation.reservationId,
                    reservation.occurredAt,
                    "cancelled",
                    "cancelled",
                    event.reasonCode,
                    cancelled.changeId(key, reservation.propertyId, reservation.reservationId),
                    key,
                ),
            )
        }
    }
}
