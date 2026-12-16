package stayready.readiness.application.support

import java.time.Instant

data class ConditionView(
    val status: String,
    val reasonCode: String?,
    val lastConfirmedAt: Instant?,
)
