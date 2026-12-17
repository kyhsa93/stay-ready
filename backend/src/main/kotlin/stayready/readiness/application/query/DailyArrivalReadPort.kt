package stayready.readiness.application.query

import java.time.LocalDate

interface DailyArrivalReadPort {
    fun timeZone(propertyId: String): String?

    fun findAll(
        propertyId: String,
        date: LocalDate,
    ): Sequence<StoredDailyArrival> = scan(propertyId, date, null, 512)

    fun position(
        propertyId: String,
        date: LocalDate,
        id: String,
    ): ArrivalPosition?

    fun scan(
        propertyId: String,
        date: LocalDate,
        after: ArrivalPosition?,
        chunkSize: Int,
    ): Sequence<StoredDailyArrival>
}
