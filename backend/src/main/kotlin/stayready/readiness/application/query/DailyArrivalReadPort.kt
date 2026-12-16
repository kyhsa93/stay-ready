package stayready.readiness.application.query

import java.time.Instant
import java.time.LocalDate

interface DailyArrivalReadPort {
    fun timeZone(propertyId: String): String?

    fun statuses(
        propertyId: String,
        date: LocalDate,
        asOf: Instant,
    ): List<DailyArrivalStatus>
}
