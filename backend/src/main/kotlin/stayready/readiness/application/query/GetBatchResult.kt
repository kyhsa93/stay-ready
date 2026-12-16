package stayready.readiness.application.query

import java.time.Instant

data class GetBatchResult(
    val id: String,
    val status: String,
    val updatedAt: Instant,
)
