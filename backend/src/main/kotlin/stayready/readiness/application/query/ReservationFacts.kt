package stayready.readiness.application.query

import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalDate

data class ReservationFacts(
    val version: Long,
    val cancelled: Boolean,
    val checkInAt: Instant,
    val checkOut: LocalDate,
    val grade: String,
    val observedAt: Instant,
)

@Component
class ReservationLookup(
    private val source: PmsSource,
) {
    fun find(
        property: String,
        reservation: String,
    ): ReservationFacts? {
        val observation = (source.reservation(property, reservation) as? ReservationResult.Found)?.observation ?: return null
        return with(observation.value) {
            ReservationFacts(reservationVersion, status == "cancelled", checkInAt, checkOutDate, requiredRoomGrade, observation.observedAt)
        }
    }
}
