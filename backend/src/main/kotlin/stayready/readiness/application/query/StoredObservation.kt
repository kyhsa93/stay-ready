package stayready.readiness.application.query

import java.time.Instant

data class StoredObservation(
    val status: String,
    val reasonCode: String?,
    val observedAt: Instant,
    val lastConfirmedAt: Instant?,
    val assigneeMissing: Boolean = false,
)
