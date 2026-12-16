package stayready.reporting.application.command

fun interface CancelledOperationLock {
    fun changeId(
        key: String,
        property: String,
        reservation: String,
    ): String?
}
