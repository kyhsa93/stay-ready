package stayready.readiness.application.adapter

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
