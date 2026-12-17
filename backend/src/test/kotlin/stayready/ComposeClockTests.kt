package stayready

import org.mockito.Mockito
import org.springframework.mock.env.MockEnvironment
import stayready.readiness.application.worker.BatchWorker
import stayready.readiness.infrastructure.BatchScheduler
import stayready.shared.clock.application.VirtualClock
import stayready.shared.clock.infrastructure.ClockConfiguration
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ComposeClockTests {
    private val config = ClockConfiguration()
    private val start = Instant.parse("2026-12-16T14:59:59Z")
    private val env = MockEnvironment().withProperty("E2E_CLOCK", start.toString())

    @Test
    fun composeClockUsesSharedOriginAcrossMidnight() {
        val wall = Clock.systemUTC()
        val before = wall.instant()
        val origin = before.minusSeconds(2)
        env.setProperty("SIM_NETWORK", "compose")
        env.setProperty("SIM_CLOCK_ORIGIN", origin.toString())
        val now = config.virtualClock(env).instant()
        assertTrue(now in start.plusSeconds(2)..start.plus(Duration.between(origin, wall.instant())))
        assertEquals("2026-12-17", now.atZone(ZoneId.of("Asia/Seoul")).toLocalDate().toString())
    }

    @Test
    fun fixedClockWithoutOrigin() {
        assertIs<VirtualClock>(config.virtualClock(env))
        env.setProperty("SIM_NETWORK", "compose")
        assertEquals(start, assertIs<VirtualClock>(config.virtualClock(env)).instant())
    }

    @Test
    fun rejectsInvalidOrNonComposeOrigin() {
        env.setProperty("SIM_CLOCK_ORIGIN", start.toString())
        assertFailsWith<IllegalArgumentException> { config.virtualClock(env) }
        env.setProperty("SIM_NETWORK", "compose")
        for (value in listOf("", "2026-12-16T15:30:00", "2026-12-16T15:30:00+09:00")) {
            env.setProperty("SIM_CLOCK_ORIGIN", value)
            assertFailsWith<IllegalArgumentException> { config.virtualClock(env) }
        }
    }

    @Test
    fun emptyQueueWaitsFourTicksButWorkAndRestartResumeImmediately() {
        val worker = Mockito.mock(BatchWorker::class.java)
        Mockito.`when`(worker.runPending()).thenReturn(false, true, true, false)
        val clock = Clock.fixed(start, ZoneId.of("UTC"))
        val scheduler = BatchScheduler(worker, clock)
        repeat(4) { scheduler.poll() }
        Mockito.verify(worker).runPending()
        repeat(3) { scheduler.poll() }
        Mockito.verify(worker, Mockito.times(4)).runPending()
        BatchScheduler(worker, clock).poll()
        Mockito.verify(worker, Mockito.times(5)).runPending()
    }

    @Test
    fun midnightScheduleDuringEmptyReadWakesNextPoll() {
        val worker = Mockito.mock(BatchWorker::class.java)
        val clock = Mockito.mock(Clock::class.java)
        Mockito.`when`(clock.instant()).thenReturn(start, start.plusSeconds(1))
        val scheduler = BatchScheduler(worker, clock)
        Mockito.`when`(worker.runPending()).thenAnswer {
            scheduler.schedule()
            false
        }
        repeat(2) { scheduler.poll() }
        Mockito.verify(worker).scheduleCurrentMinute()
        Mockito.verify(worker, Mockito.times(2)).runPending()
    }

    @Test
    fun schedulesOnceWhenBusinessMinuteChanges() {
        val worker = Mockito.mock(BatchWorker::class.java)
        val clock = Mockito.mock(Clock::class.java)
        Mockito.`when`(clock.instant()).thenReturn(start, start, start.plusSeconds(1), start.plusSeconds(2))
        val scheduler = BatchScheduler(worker, clock)
        scheduler.schedule()
        Mockito.verifyNoInteractions(worker)
        scheduler.poll()
        scheduler.schedule()
        scheduler.schedule()
        Mockito.verify(worker).scheduleCurrentMinute()
        scheduler.poll()
        Mockito.verify(worker, Mockito.times(2)).runPending()
    }
}
