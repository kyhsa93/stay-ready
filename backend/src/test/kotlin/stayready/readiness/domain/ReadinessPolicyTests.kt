package stayready.readiness.domain

import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

class ReadinessPolicyTests {
    private val now = Instant.parse("2026-12-16T06:30:00Z")
    private val zone = ZoneId.of("Asia/Seoul")
    private val start = LocalDate.of(2026, 12, 16)
    private val period = RoomPeriod("1203", start, start.plusDays(2))
    private val reservation =
        Reservation("A", "confirmed", 12, now.plusSeconds(1800), period.endsOn, "standard", 7, listOf(period), emptyList())
    private val room = RoomCondition("1203", true, true, false, "staff")
    private val grant = AccessGrant("g1", "1203", 7, "active")
    private val notice = GuestNotice("k", "1203", 7, "succeeded", "n1", now)
    private val normal =
        ReadinessEvidence(
            Observation(reservation, now),
            Observation(room, now),
            Observation(listOf(grant), now),
            Observation(listOf(notice), now),
        )

    private fun assess(evidence: ReadinessEvidence) = ReadinessPolicy().assess(evidence, now, zone)

    private fun issue(
        evidence: ReadinessEvidence,
        kind: String,
        reason: String,
    ) {
        val result = assess(evidence)
        assertEquals("not-ready", result.readiness)
        assertEquals(5, result.conditions.size)
        assertEquals(reason, result.conditions.getValue(kind).reasonCode)
    }

    @Test
    fun onlyConfirmedArrivalsTodayCanBeReady() {
        assertEquals("ready", assess(normal).readiness)
        for (excluded in listOf(reservation.copy(status = "cancelled"), reservation.copy(checkInAt = now.minusSeconds(86400)))) {
            assertEquals("excluded", assess(normal.copy(reservation = Observation(excluded, now))).readiness)
        }
    }

    @Test
    fun entireStayMustBeExclusive() {
        val second = period.copy(startsOn = start.plusDays(1))
        val first = period.copy(endsOn = second.startsOn)

        fun stay(value: Reservation) = normal.copy(reservation = Observation(value, now))
        issue(stay(reservation.copy(assignments = emptyList())), "assignment", "unassigned")
        issue(stay(reservation.copy(assignments = listOf(first))), "assignment", "partial-assignment")
        issue(stay(reservation.copy(overlaps = listOf(second))), "assignment", "overlapping-assignment")
        issue(stay(reservation.copy(assignments = listOf(period, second))), "assignment", "overlapping-assignment")
        val next = period.copy(startsOn = period.endsOn, endsOn = period.endsOn.plusDays(1))
        assertEquals("ready", assess(stay(reservation.copy(assignments = listOf(second, first), overlaps = listOf(next)))).readiness)
    }

    @Test
    fun independentRoomConditions() {
        fun state(value: RoomCondition) = normal.copy(housekeeping = Observation(value, now))
        issue(state(room.copy(cleaned = false)), "housekeeping", "cleaning-incomplete")
        issue(state(room.copy(inspected = false)), "housekeeping", "inspection-incomplete")
        issue(state(room.copy(outOfService = true)), "assignment", "out-of-service")
        issue(state(room.copy(roomId = "1205")), "housekeeping", "room-mismatch")
    }

    @Test
    fun grantsAndDispatchMustMatchLatestRoomAndVersion() {
        fun access(vararg list: AccessGrant) = normal.copy(grants = Observation(list.toList(), now))
        val previous = AccessGrant("old", "1205", 6, "active")
        issue(access(), "access", "grant-missing")
        issue(access(grant.copy(roomId = "1205")), "access", "grant-room-mismatch")
        issue(access(grant, previous), "access", "previous-grant-not-revoked")
        assertEquals("ready", assess(access(grant, previous.copy(status = "revoked"))).readiness)
        for (wrong in listOf(notice.copy(assignmentVersion = 6), notice.copy(roomId = "1205"), notice.copy(status = "pending"))) {
            issue(normal.copy(notices = Observation(listOf(wrong), now)), "notice", "notice-missing")
        }
    }

    @Test
    fun unavailableOrExpiredEvidenceIsNeverAConfirmedFailure() {
        val expiry = now.minusSeconds(120)
        val stale = normal.copy(housekeeping = Observation(room, expiry), lastConfirmed = mapOf("housekeeping" to expiry))
        assertEquals(Condition("unknown", "expired", expiry), assess(stale).conditions["housekeeping"])
        assertEquals("ready", assess(stale.copy(housekeeping = Observation(room, expiry.plusSeconds(1)))).readiness)
        issue(normal.copy(reservation = null), "reservation", "source-unavailable")
        issue(normal.copy(grants = null), "access", "source-unavailable")
        issue(normal.copy(notices = null), "notice", "source-unavailable")
    }
}
