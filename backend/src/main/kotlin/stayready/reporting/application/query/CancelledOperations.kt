package stayready.reporting.application.query

fun interface CancelledOperations {
    fun changeId(
        key: String,
        property: String,
        reservation: String,
    ): String?
}
