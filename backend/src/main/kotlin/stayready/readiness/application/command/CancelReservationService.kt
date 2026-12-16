package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.platform.application.Transactions
import stayready.platform.application.version
import stayready.readiness.application.adapter.GetReservationResult
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelReservationService(
    private val store: CancellationStore,
    private val tx: Transactions,
    private val mapper: JsonMapper,
    private val clock: Clock,
    private val publisher: CancellationEvents,
) : CancellationEffect {
    fun handle(fact: ExternalFact): Boolean {
        if (fact.event.producer != "pms") return false
        val version =
            when (val refresh = fact.refresh) {
                RefreshSourceResult.Versioned -> {
                    if (fact.event.eventType != "ReservationCancelled") return false
                    requireNotNull(mapper.readTree(fact.event.json).required("data").version("reservationVersion"))
                }

                is RefreshSourceResult.Booking -> {
                    val booking = (refresh.current as? GetReservationResult.Found)?.observation?.value ?: return false
                    if (booking.status != "cancelled") return false
                    booking.reservationVersion
                }

                else -> {
                    return false
                }
            }
        cancel(fact.event.propertyId, requireNotNull(fact.reservationId), version)
        return true
    }

    fun cancel(
        property: String,
        reservation: String,
        version: Long,
    ): Boolean =
        tx.withArrivalLock(property, reservation) {
            val event = ReservationCancelledEvent(property, reservation, version, clock.instant())
            if (!store.exclude(event)) return@withArrivalLock false
            publish(event)
            true
        } ?: false

    override fun cancel(check: CompletedCheck) {
        val ticket = check.work.ticket
        val booking = requireNotNull(check.evidence.reservation).value
        require(booking.status == "cancelled" && booking.id == ticket.reservation)
        publish(ReservationCancelledEvent(ticket.property, ticket.reservation, booking.reservationVersion, check.at))
    }

    private fun publish(event: ReservationCancelledEvent) {
        store.closeProblems(event)
        publisher.cancelled(event)
    }
}
