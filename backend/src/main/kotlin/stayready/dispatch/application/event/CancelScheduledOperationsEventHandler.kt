package stayready.dispatch.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import stayready.delivery.application.event.PendingOperationsCancelledEvent
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.command.ScheduledOperationLock
import stayready.platform.application.bus.EventBus
import stayready.platform.application.bus.EventHandler

@Order(2)
@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelScheduledOperationsEventHandler(
    private val scheduled: ScheduledOperationLock,
    private val ledger: OperationLedger,
    private val publisher: EventBus,
) : EventHandler<ReservationCancelledEvent> {
    override fun handle(event: ReservationCancelledEvent) {
        val keys = scheduled.lockKeys(event.propertyId, event.reservationId)
        if (keys.isEmpty()) return
        check(ledger.cancelScheduled(event.propertyId, event.reservationId, event.occurredAt) == keys.size)
        publisher.publish(PendingOperationsCancelledEvent(event, keys))
    }
}
