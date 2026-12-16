package stayready.dispatch.application.query

fun interface ScheduledOperations {
    fun lockKeys(
        property: String,
        reservation: String,
    ): List<String>
}
