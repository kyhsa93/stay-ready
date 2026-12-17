package stayready.readiness.application.query

import java.time.LocalDate

interface DailyArrivalReadPort {
    fun timeZone(propertyId: String): String?

    fun findAll(
        propertyId: String,
        date: LocalDate,
    ): List<StoredDailyArrival>
}
