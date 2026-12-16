package stayready.readiness.application.command

import java.time.Instant

interface HousekeepingDelays {
    fun resolve(
        ticket: CheckTicket,
        at: Instant,
        exceptVersion: Long? = null,
    )

    fun open(
        ticket: CheckTicket,
        version: Long,
        at: Instant,
    ): String

    fun published(key: String): Boolean

    fun current(
        property: String,
        reservation: String,
        problem: String,
        room: String,
        priority: String,
    ): Boolean
}
