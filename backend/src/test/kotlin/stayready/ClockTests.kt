package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.mock.env.MockEnvironment
import stayready.shared.arrival.application.BusinessDay
import stayready.shared.clock.application.VirtualClock
import stayready.shared.clock.infrastructure.ClockConfiguration
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClockTests {
    @Test
    fun localMidnightChangesTheTargetOnlyAtTheProperty() {
        AnnotationConfigApplicationContext().use { app ->
            app.environment = MockEnvironment().withProperty("E2E_CLOCK", "2026-12-16T23:59:59+09:00")
            app.register(ClockConfiguration::class.java)
            app.refresh()
            val clock = app.getBean(Clock::class.java)
            val control = app.getBean(VirtualClock::class.java)
            val localClock = clock.withZone(ZoneId.of("Asia/Seoul"))
            assertEquals(Instant.parse("2026-12-16T14:59:59Z"), clock.instant())
            assertEquals(ZoneOffset.UTC, clock.zone)
            val first = BusinessDay.at(clock.instant(), "Asia/Seoul")
            assertEquals(LocalDate.of(2026, 12, 16), first.date)
            assertTrue(clock.instant() in first)
            control.advance(Duration.ofSeconds(1))
            val second = BusinessDay.at(clock.instant(), "Asia/Seoul")
            assertEquals(first.endsAt, second.startsAt)
            assertFalse(clock.instant() in first)
            assertTrue(clock.instant() in second)
            assertEquals(LocalDate.of(2026, 12, 17), second.date)
            assertEquals(second.date, LocalDate.now(localClock))
            assertEquals(first.date, BusinessDay.at(clock.instant(), "UTC").date)
            assertFailsWith<IllegalArgumentException> { control.advance(Duration.ofSeconds(-1)) }
            control.set(Instant.parse("2026-12-16T03:00:00Z"))
            val today = BusinessDay.at(clock.instant(), "Asia/Seoul")
            val arrivals = (-1L..1L).map { clock.instant().plus(Duration.ofDays(it)) }
            assertEquals(listOf(clock.instant()), arrivals.filter { it in today })
        }
    }

    @Test
    fun springClockWithoutOverridesUsesUtc() {
        AnnotationConfigApplicationContext().use { app ->
            app.environment = MockEnvironment()
            app.register(ClockConfiguration::class.java)
            app.refresh()
            assertEquals(Clock.systemUTC(), app.getBean(Clock::class.java))
            assertTrue(app.getBeansOfType(VirtualClock::class.java).isEmpty())
        }
    }

    @Test
    fun calendarDayMayNotLastTwentyFourHours() {
        val day = BusinessDay.at(Instant.parse("2026-03-08T16:00:00Z"), "America/New_York")
        assertEquals(Duration.ofHours(23), Duration.between(day.startsAt, day.endsAt))
    }
}
