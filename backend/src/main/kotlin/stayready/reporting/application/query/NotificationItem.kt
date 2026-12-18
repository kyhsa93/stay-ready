package stayready.reporting.application.query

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
)
