package stayready

import org.junit.jupiter.api.Test
import stayready.readiness.application.query.CurrentAssessment
import stayready.readiness.application.query.StoredObservation
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CurrentAssessmentTests {
    private val now = Instant.parse("2026-12-16T06:30:00Z")
    private val checkIn = now.plusSeconds(1800)
    private val ready =
        listOf("reservation", "assignment", "housekeeping", "access", "notice")
            .associateWith { StoredObservation("met", null, now, now) }

    @Test
    fun expiryRetainsLastConfirmationAndProvidesAction() {
        val old = now.minusSeconds(120)
        val met = StoredObservation("met", null, old, old)
        val expired = CurrentAssessment.from(ready + ("access" to met), true, true, checkIn, now, null)
        assertEquals("not-ready", expired.readiness)
        assertEquals("urgent", expired.priority)
        assertEquals("unknown", expired.conditions.getValue("access").status)
        assertEquals(old, expired.conditions.getValue("access").lastConfirmedAt)
        assertEquals(listOf("expired"), expired.reasonCodes)
        assertEquals("현재 배정의 출입 권한 확인", expired.recommendedAction)
        val current = CurrentAssessment.from(ready, true, true, checkIn, now, null)
        assertEquals("ready", current.readiness)
        assertNull(current.recommendedAction)
    }

    @Test
    fun unavailableAndBlockedCases() {
        val missing = CurrentAssessment.from(emptyMap(), false, true, checkIn, now, null)
        assertEquals(5, missing.conditions.size)
        assertTrue(missing.conditions.values.all { it.status == "unknown" && it.lastConfirmedAt == null })
        val blocked = CurrentAssessment.from(ready, false, false, checkIn, now, "no-eligible-room")
        assertEquals("unmet", blocked.conditions.getValue("assignment").status)
        assertEquals("가용 객실 확보 후 후보 재조회", blocked.recommendedAction)
    }
}
