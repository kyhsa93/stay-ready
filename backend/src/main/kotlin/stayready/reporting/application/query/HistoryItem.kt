package stayready.reporting.application.query

import java.time.Instant

data class HistoryItem(
    val occurredAt: Instant,
    val kind: String,
    val result: String,
    val reason: String?,
    val operationKey: String?,
    val roomChangeId: String?,
)
