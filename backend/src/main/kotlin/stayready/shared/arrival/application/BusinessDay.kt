package stayready.shared.arrival.application

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class BusinessDay private constructor(
    val date: LocalDate,
    val startsAt: Instant,
    val endsAt: Instant,
) {
    operator fun contains(instant: Instant): Boolean = instant >= startsAt && instant < endsAt

    companion object {
        fun at(
            instant: Instant,
            timeZone: String,
        ): BusinessDay {
            val zone = ZoneId.of(timeZone)
            val date = instant.atZone(zone).toLocalDate()
            return BusinessDay(date, date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant())
        }
    }
}
