package stayready.readiness.application.command

import stayready.readiness.application.adapter.Arrival
import java.time.Instant
import java.time.LocalDate

interface BatchQueue {
    fun zones(): Map<String, String>

    fun pending(): List<ExecuteBatchCommand>

    fun target(command: ExecuteBatchCommand): Pair<LocalDate, String>?

    fun ensureArrival(
        property: String,
        date: LocalDate,
        arrival: Arrival,
    )

    fun checkStatus(id: String): String?

    fun finish(
        command: ExecuteBatchCommand,
        success: Boolean,
        at: Instant,
    )
}
