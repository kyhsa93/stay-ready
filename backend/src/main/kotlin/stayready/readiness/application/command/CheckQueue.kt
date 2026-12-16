package stayready.readiness.application.command

import java.time.Instant
import java.time.ZoneId

interface CheckQueue {
    fun pending(): List<String>

    fun load(id: String): CheckWork?

    fun lockPropertyZone(property: String): ZoneId

    fun lastConfirmed(ticket: CheckTicket): Map<String, Instant>

    fun blockedReason(ticket: CheckTicket): String?
}
