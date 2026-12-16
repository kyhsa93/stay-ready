package stayready.readiness.application.command

import stayready.readiness.application.event.CheckCompletedEvent
import java.time.Instant

interface CheckQueue {
    fun pending(): List<String>

    fun load(id: String): CheckWork?

    fun lastConfirmed(ticket: CheckTicket): Map<String, Instant>

    fun blockedReason(ticket: CheckTicket): String?

    fun save(check: CheckCompletedEvent)
}
