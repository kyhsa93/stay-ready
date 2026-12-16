package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.version
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.command.CancelReservationCommand
import stayready.readiness.application.command.CancelReservationCommandHandler
import stayready.readiness.application.command.RefreshSourceResult
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReservationCancellationEventHandler(
    private val cancel: CancelReservationCommandHandler,
    private val mapper: JsonMapper,
) {
    fun handle(event: ExternalFactEvent): Boolean {
        if (event.event.producer != "pms") return false
        val version =
            when (val refresh = event.refresh) {
                RefreshSourceResult.Versioned -> {
                    if (event.event.eventType != "ReservationCancelled") return false
                    requireNotNull(mapper.readTree(event.event.json).required("data").version("reservationVersion"))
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
        cancel.execute(CancelReservationCommand(event.event.propertyId, requireNotNull(event.reservationId), version))
        return true
    }
}
