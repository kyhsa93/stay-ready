package stayready

import org.junit.jupiter.api.Test
import stayready.readiness.domain.Assessment
import stayready.readiness.domain.CheckBasis
import stayready.readiness.domain.Condition
import stayready.readiness.domain.OpenProblem
import stayready.readiness.domain.ReadinessCase
import stayready.readiness.domain.ReadinessEvidence
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadinessCaseTests {
    private val now = Instant.parse("2026-12-16T06:00:00Z")
    private val problems = listOf(OpenProblem("a", "101", "fault", now), OpenProblem("h", "5", "housekeeping-delay", now))
    private val evidence = ReadinessEvidence(null, null, null, null)
    private val recovered =
        Assessment("ready", mapOf("assignment" to Condition("met", null, now), "housekeeping" to Condition("met", null, now)))

    private fun restore(cancelled: Boolean) = ReadinessCase.restore("p", "A", CheckBasis(3, 12, 5, cancelled), !cancelled, problems)

    @Test
    fun tc42OldRecoveryDoesNotCloseCurrentProblems() {
        val case = restore(false)
        case.reviseAssignment(2, recovered, evidence, now)
        case.reviseHousekeeping(2, recovered, evidence, now)
        assertTrue(case.changes.closed.isEmpty())
        case.reviseAssignment(3, recovered, evidence, now)
        assertEquals(setOf("a"), case.changes.closed.keys)
        case.reviseHousekeeping(3, recovered, evidence, now)
        assertEquals(setOf("h", "a"), case.changes.closed.keys)
    }

    @Test
    fun tc29CancellationRejectsOlderVersionsAndClosesBothKinds() {
        val case = restore(false)
        assertFalse(case.cancel(11))
        assertTrue(case.cancel(12))
        val cancelled = restore(true)
        assertFalse(cancelled.cancel(12))
        cancelled.closeProblems(now)
        assertEquals(mapOf("a" to now, "h" to now), cancelled.changes.closed)
    }
}
