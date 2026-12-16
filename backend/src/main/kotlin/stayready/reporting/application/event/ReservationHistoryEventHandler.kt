package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.delivery.application.event.ReservationCancelledEvent

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReservationHistoryEventHandler(
    private val history: ReservationHistory,
) {
    @Order(3)
    @EventListener
    fun handle(event: ReservationCancelledEvent) {
        history.record(HistoryEntry(event.propertyId, event.reservationId, event.occurredAt, "reservation", "cancelled"))
    }
}
