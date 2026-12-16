package stayready.readiness.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

abstract class ReadinessPolicyFixture {
    protected val now = Instant.parse("2026-12-16T06:30:00Z")
    protected val zone = ZoneId.of("Asia/Seoul")
    protected val start = LocalDate.of(2026, 12, 16)
    protected val period = RoomPeriod("1203", start, start.plusDays(2))
    protected val reservation =
        Reservation("A", "confirmed", 12, now.plusSeconds(1800), period.endsOn, "standard", 7, listOf(period), emptyList())
    protected val room = RoomCondition("1203", true, true, false, "staff")
    protected val grant = AccessGrant("g1", "1203", 7, "active")
    protected val notice = GuestNotice("k", "1203", 7, "succeeded", "n1", now)
    protected val normal =
        ReadinessEvidence(
            Observation(reservation, now),
            Observation(room, now),
            Observation(listOf(grant), now),
            Observation(listOf(notice), now),
        )

    protected fun assess(evidence: ReadinessEvidence) = ReadinessPolicy().assess(evidence, now, zone)
}
