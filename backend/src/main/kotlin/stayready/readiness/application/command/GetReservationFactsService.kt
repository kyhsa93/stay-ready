package stayready.readiness.application.command

import org.springframework.stereotype.Component
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter

@Component
class GetReservationFactsService(
    private val source: PmsAdapter,
) {
    fun find(
        property: String,
        reservation: String,
    ): GetReservationFactsResult? {
        val observation = (source.reservation(property, reservation) as? GetReservationResult.Found)?.observation ?: return null
        return with(observation.value) {
            GetReservationFactsResult(
                reservationVersion,
                status == "cancelled",
                checkInAt,
                checkOutDate,
                requiredRoomGrade,
                observation.observedAt,
            )
        }
    }
}
