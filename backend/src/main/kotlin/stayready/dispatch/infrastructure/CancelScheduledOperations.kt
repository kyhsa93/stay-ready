package stayready.dispatch.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import stayready.delivery.application.PendingOperationsCancelled
import stayready.delivery.application.ReservationCancelled
import stayready.dispatch.application.OperationLedger

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelScheduledOperations(
    private val jdbc: JdbcTemplate,
    private val ledger: OperationLedger,
    private val publisher: ApplicationEventPublisher,
) {
    @EventListener
    fun cancel(event: ReservationCancelled) {
        val keys =
            jdbc
                .queryForList(
                    "SELECT operation_key FROM operation WHERE property_id=? AND reservation_id=? AND status='scheduled' FOR UPDATE",
                    String::class.java,
                    event.propertyId,
                    event.reservationId,
                ).requireNoNulls()
        if (keys.isEmpty()) return
        check(ledger.cancelScheduled(event.propertyId, event.reservationId, event.occurredAt) == keys.size)
        publisher.publishEvent(PendingOperationsCancelled(event, keys))
    }
}
