package stayready.readiness.application.command

import java.time.Instant
import java.time.LocalDate

data class GetReservationFactsResult(
    val version: Long,
    val cancelled: Boolean,
    val checkInAt: Instant,
    val checkOut: LocalDate,
    val grade: String,
    val observedAt: Instant,
)
