package stayready.dispatch.application.query

import java.time.Instant

data class ChangeOperation(
    val kind: String,
    val status: String,
    val lastUpdatedAt: Instant,
)
