package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.platform.application.bus.EventHandler
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow

@Order(3)
@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReservationHistoryEventHandler(
    private val history: HistoryProjection,
) : EventHandler<ReservationCancelledEvent> {
    override fun handle(event: ReservationCancelledEvent) {
        history.record(HistoryRow(event.propertyId, event.reservationId, event.occurredAt, "reservation", "cancelled"))
    }
}
