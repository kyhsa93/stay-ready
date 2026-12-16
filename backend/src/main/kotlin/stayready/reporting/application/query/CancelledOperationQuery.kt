package stayready.reporting.application.query

fun interface CancelledOperationQuery {
    fun changeId(
        key: String,
        property: String,
        reservation: String,
    ): String?
}
