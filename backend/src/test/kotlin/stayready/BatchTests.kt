package stayready

import org.junit.jupiter.api.Test
import stayready.readiness.domain.Batch
import stayready.readiness.domain.BatchArrival
import stayready.readiness.domain.BatchDecision
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BatchTests {
    private val today = LocalDate.parse("2026-12-16")
    private val midnight = Instant.parse("2026-12-16T15:00:00Z")
    private val now = midnight.minusMillis(1)
    private val batch = assertIs<BatchDecision.Accepted>(Batch.schedule("p", "b", today, "Asia/Seoul", now, null)).batch

    @Test
    fun b01ReplayPrecedesDayValidationAndCannotResetOutcome() {
        assertTrue(batch.finish(emptyList(), now))
        assertEquals(BatchDecision.Replay, Batch.schedule("p", "b", today, "Asia/Seoul", midnight, batch))
        assertEquals(BatchDecision.Conflict, Batch.schedule("p", "b", today.plusDays(1), "Asia/Seoul", midnight, batch))
        assertEquals(BatchDecision.WrongDay, Batch.schedule("p", "new", today, "Asia/Seoul", midnight, null))
        assertFalse(batch.finish(null, midnight))
        assertEquals("succeeded", batch.status)
        assertEquals(now, batch.updated)
    }

    @Test
    fun tc13OnlyConfirmedLocalArrivalsCanStartChecks() {
        fun register(
            at: Instant,
            status: String,
        ) = BatchArrival.register(batch, "a", 3, "A", at, today.plusDays(1), status, now)
        assertNull(register(midnight, "confirmed"))
        assertNull(register(now, "cancelled"))
        assertNotNull(register(now, "confirmed"))
        assertTrue(batch.finish(listOf("completed", "superseded"), now))
        assertEquals("succeeded", batch.status)
        assertNull(register(now, "confirmed"))
    }

    @Test
    fun tc10MissingCheckStatusFailsTheWholeBatch() {
        assertTrue(batch.finish(listOf("completed", null), now))
        assertEquals("failed", batch.status)
        assertFalse(batch.finish(emptyList(), midnight))
        assertEquals("failed", batch.status)
    }
}
