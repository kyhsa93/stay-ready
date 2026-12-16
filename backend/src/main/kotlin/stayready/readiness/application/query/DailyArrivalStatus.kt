package stayready.readiness.application.query

import java.time.Instant

data class DailyArrivalStatus(
    val reservationId: String,
    val checkInAt: Instant,
    val roomId: String?,
    val readiness: String,
    val priority: String,
    val reasonCodes: List<String>,
)
