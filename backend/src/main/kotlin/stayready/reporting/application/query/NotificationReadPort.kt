package stayready.reporting.application.query

fun interface NotificationReadPort {
    fun latest(propertyId: String): List<NotificationItem>
}
