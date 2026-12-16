package stayready.readiness.application.command

interface HousekeepingDelays {
    fun published(key: String): Boolean

    fun current(
        property: String,
        reservation: String,
        problem: String,
        room: String,
        priority: String,
    ): Boolean
}
