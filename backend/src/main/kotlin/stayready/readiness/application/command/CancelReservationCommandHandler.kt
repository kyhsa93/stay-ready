package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.platform.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelReservationCommandHandler(
    private val store: CancellationStore,
    private val tx: Transactions,
    private val clock: Clock,
    private val publisher: CancellationEvents,
) {
    fun execute(command: CancelReservationCommand): Boolean {
        val (property, reservation, version) = command
        return tx.withArrivalLock(property, reservation) {
            val event = ReservationCancelledEvent(property, reservation, version, clock.instant())
            if (!store.exclude(event)) return@withArrivalLock false
            store.closeProblems(event)
            publisher.cancelled(event)
            true
        } ?: false
    }
}
