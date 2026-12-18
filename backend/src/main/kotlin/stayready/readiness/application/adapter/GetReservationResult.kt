package stayready.readiness.application.adapter

import stayready.readiness.domain.Observation
import stayready.readiness.domain.Reservation

sealed interface GetReservationResult {
    data class Found(
        val observation: Observation<Reservation>,
    ) : GetReservationResult {
        fun matches(
            reservation: String,
            version: Long,
            assignment: Long,
            room: String,
            start: java.time.LocalDate,
            end: java.time.LocalDate,
            zone: java.time.ZoneId,
            at: java.time.Instant,
        ): Boolean {
            val booking = observation.value
            if (booking.id != reservation || booking.reservationVersion != version || booking.assignmentVersion != assignment ||
                booking.checkInAt.atZone(zone).toLocalDate() != start || booking.checkOutDate != end ||
                booking.assignments.firstOrNull()?.roomId != room
            ) {
                return false
            }
            val check =
                stayready.readiness.domain.ReadinessPolicy().assess(
                    stayready.readiness.domain.ReadinessEvidence(observation, null, null, null),
                    at,
                    zone,
                )
            return check.conditions.getValue("reservation").status == "met" &&
                check.conditions.getValue("assignment").status != "unmet"
        }
    }

    data object Missing : GetReservationResult

    data object Unknown : GetReservationResult
}
