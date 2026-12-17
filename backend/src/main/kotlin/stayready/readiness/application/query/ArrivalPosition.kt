package stayready.readiness.application.query

import java.time.Instant

data class ArrivalPosition(
    val checkIn: Instant,
    val id: String,
)
