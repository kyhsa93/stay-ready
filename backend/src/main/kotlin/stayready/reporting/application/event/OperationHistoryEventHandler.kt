package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.delivery.application.event.PendingOperationsCancelledEvent
import stayready.platform.application.bus.EventHandler
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow
import stayready.reporting.application.command.CancelledOperationLock

@Order(3)
@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationHistoryEventHandler(
    private val cancelled: CancelledOperationLock,
    private val history: HistoryProjection,
) : EventHandler<PendingOperationsCancelledEvent> {
    override fun handle(event: PendingOperationsCancelledEvent) {
        val reservation = event.reservation
        for (key in event.operationKeys) {
            history.record(
                HistoryRow(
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
