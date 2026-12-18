package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonInclude
import java.time.Instant

data class HistoryItem(
    val occurredAt: Instant,
    val kind: String,
    val result: String,
    val reason: String?,
    val operationKey: String?,
    val roomChangeId: String?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val event: NotificationItem? = null,
)
