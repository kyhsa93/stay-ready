package stayready.readiness.application.support

import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ResponsePolicyTests {
    private val checkIn = Instant.parse("2026-12-16T16:00:00+09:00")
    private val early = checkIn.minusSeconds(10800)
    private val passed =
        listOf("reservation", "assignment", "housekeeping", "access", "notice").associateWith {
            ConditionView("met", null, early)
        }

    private fun issue(
        kind: String,
        reason: String,
        status: String = "unmet",
    ) = ResponseAssessment("not-ready", passed + (kind to ConditionView(status, reason, early)))

    @Test
    fun housekeepingThresholdsDoNotAlterReadiness() {
        val delayed = issue("housekeeping", "inspection-incomplete")
        val expected = mapOf(7201L to "normal", 7200L to "normal", 7199L to "watch", 1801L to "watch", 1800L to "urgent", 1799L to "urgent")
        expected.forEach { (seconds, priority) ->
            val advice = ResponsePolicy.recommend(delayed, checkIn, checkIn.minusSeconds(seconds))
            assertEquals(priority, advice.priority)
            assertEquals(listOf("inspection-incomplete"), advice.reasonCodes)
            assertEquals(if (priority == "normal") null else "담당자에게 검수 완료 요청", advice.recommendedAction)
        }
        assertEquals("not-ready", delayed.readiness)
    }

    @Test
    fun notifiedFaultIsUrgentEvenBeforeHousekeepingWindow() {
        val fault = issue("assignment", "out-of-service")
        assertEquals("urgent", ResponsePolicy.recommend(fault, checkIn, early).priority)
        val missing = issue("notice", "expired", "unknown")
        assertEquals("urgent", ResponsePolicy.recommend(missing, checkIn, early, notifiedRoomFault = true).priority)
    }

    @Test
    fun distinguishBlockedAndUnconfirmedWithoutGeneratingCommands() {
        val blocked = issue("access", "previous-grant-not-revoked")
        val failed = ResponsePolicy.recommend(blocked, checkIn, early, "permanent-failure")
        val pending = ResponsePolicy.recommend(blocked, checkIn, early, "unknown")
        assertEquals("urgent", failed.priority)
        assertEquals("urgent", pending.priority)
        assertNotEquals(failed.recommendedAction, pending.recommendedAction)
        assertEquals(listOf("unknown", "previous-grant-not-revoked"), pending.reasonCodes)
        assertEquals("이전 권한 회수 확인", ResponsePolicy.recommend(blocked, checkIn, early).recommendedAction)
        assertEquals("가용 객실 확보 후 후보 재조회", ResponsePolicy.recommend(blocked, checkIn, early, "no-eligible-room").recommendedAction)
    }

    @Test
    fun readyAndExcludedDoNotRequestAction() {
        val normal = ResponseAdvice("normal", null, emptyList())
        assertEquals(normal, ResponsePolicy.recommend(ResponseAssessment("ready", passed), checkIn, checkIn))
        assertEquals(normal, ResponsePolicy.recommend(ResponseAssessment("excluded", passed), checkIn, checkIn, "unknown", true))
    }
}
