package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonInclude
import java.time.Instant

data class NotificationItem(
    val eventId: String,
    val producer: String,
    val eventType: String,
    val receivedAt: Instant,
    val reservationId: String?,
    val roomId: String?,
    val cleaned: Boolean?,
    val inspected: Boolean?,
    val outOfService: Boolean?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val previousRoomId: String? = null,
)
