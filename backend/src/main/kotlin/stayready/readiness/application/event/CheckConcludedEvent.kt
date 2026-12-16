package stayready.readiness.application.event

import java.time.Instant

data class CheckConcludedEvent(
    val property: String,
    val reservation: String,
    val at: Instant,
    val result: String,
    val reason: String?,
)
