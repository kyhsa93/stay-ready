package stayready.dispatch.application.query

fun interface ScheduledOperationQuery {
    fun lockKeys(
        property: String,
        reservation: String,
    ): List<String>
}
