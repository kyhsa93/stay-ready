package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.delivery.application.event.PendingOperationsCancelledEvent
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.reporting.application.command.CancelledOperationLock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancellationHistoryHandler(
    private val cancelled: CancelledOperationLock,
    private val history: ReservationHistory,
) {
    @Order(3)
    @EventListener
    fun excluded(event: ReservationCancelledEvent) {
        history.record(HistoryEntry(event.propertyId, event.reservationId, event.occurredAt, "reservation", "cancelled"))
    }

    @Order(3)
    @EventListener
    fun record(event: PendingOperationsCancelledEvent) {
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
