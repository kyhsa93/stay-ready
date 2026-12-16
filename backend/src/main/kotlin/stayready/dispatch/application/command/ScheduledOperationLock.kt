package stayready.dispatch.application.command

fun interface ScheduledOperationLock {
    fun lockKeys(
        property: String,
        reservation: String,
    ): List<String>
}
