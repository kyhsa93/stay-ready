package stayready.readiness.application.query

import stayready.platform.application.Snapshot
import stayready.readiness.domain.Observation
import stayready.readiness.domain.Reservation
import java.time.Instant
import java.time.LocalDate

data class Arrival(
    val id: String,
    val status: String,
    val reservationVersion: Long,
    val checkInAt: Instant,
    val checkOutDate: LocalDate,
    val requiredRoomGrade: String,
)

sealed interface ReservationResult {
    data class Found(
        val observation: Observation<Reservation>,
    ) : ReservationResult

    data object Missing : ReservationResult

    data object Unknown : ReservationResult
}

interface PmsSource {
    fun arrivals(
        propertyId: String,
        arrivalDate: LocalDate,
    ): Snapshot<Arrival>

    fun reservation(
        propertyId: String,
        reservationId: String,
    ): ReservationResult
}
