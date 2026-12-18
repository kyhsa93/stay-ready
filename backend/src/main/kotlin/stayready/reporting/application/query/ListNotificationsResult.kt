package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonProperty

data class ListNotificationsResult(
    @get:JsonProperty("items") val notifications: List<NotificationItem>,
)
