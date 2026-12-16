package stayready.readiness.application.command

import java.time.Instant
import java.time.LocalDate

interface BatchSchedule {
    fun lockTimeZone(propertyId: String): String?

    fun scheduledDate(
        propertyId: String,
        checkId: String,
    ): LocalDate?

    fun insert(
        command: ScheduleBatchCommand,
        at: Instant,
    )
}
