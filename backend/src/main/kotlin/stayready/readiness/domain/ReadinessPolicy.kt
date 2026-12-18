package stayready.readiness.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Condition(
    val status: String,
    val reasonCode: String?,
    val lastConfirmedAt: Instant?,
)

data class Assessment(
    val readiness: String,
    val conditions: Map<String, Condition>,
)

class ReadinessPolicy(
    private val lifetime: Duration = Duration.ofSeconds(120),
) {
    init {
        require(!lifetime.isNegative && !lifetime.isZero)
    }

    fun assess(
        evidence: ReadinessEvidence,
        now: Instant,
        zone: ZoneId,
        expectedNotice: String? = null,
        revoking: Boolean = false,
    ): Assessment {
        val conditions = mutableMapOf<String, Condition>()

        fun unknown(
            kind: String,
            reason: String,
        ) {
            conditions[kind] = Condition("unknown", reason, evidence.lastConfirmed[kind])
        }

        fun confirmed(
            kind: String,
            reason: String?,
            at: Instant,
        ) {
            conditions[kind] = Condition(if (reason == null) "met" else "unmet", reason, at)
        }

        fun <T> fresh(
            kind: String,
            source: Observation<T>?,
        ): Observation<T>? {
            val reason =
                when {
                    source == null -> "source-unavailable"
                    source.observedAt > now -> "invalid-observation-time"
                    Duration.between(source.observedAt, now) >= lifetime -> "expired"
                    else -> return source
                }
            unknown(kind, reason)
            return null
        }

        val source = fresh("reservation", evidence.reservation)
        val reservation = source?.value
        val checkIn = reservation?.checkInAt?.atZone(zone)?.toLocalDate()
        val excluded =
            if (reservation != null && checkIn != null) {
                val reason =
                    when {
                        reservation.status == "cancelled" -> "cancelled"
                        reservation.status != "confirmed" -> "invalid-reservation"
                        checkIn != now.atZone(zone).toLocalDate() -> "not-today"
                        checkIn >= reservation.checkOutDate -> "invalid-period"
                        else -> null
                    }
                confirmed("reservation", reason, source.observedAt)
                reason != null
            } else {
                false
            }
        if (reservation == null || checkIn == null || excluded) {
            for (kind in listOf("assignment", "housekeeping", "access", "notice")) unknown(kind, "reservation-unavailable")
            return Assessment(if (excluded) "excluded" else "not-ready", conditions)
        }
        val problem = assignmentProblem(reservation, checkIn)
        if (problem != null) {
            confirmed("assignment", problem, source.observedAt)
            for (kind in listOf("housekeeping", "access", "notice")) unknown(kind, "assignment-unavailable")
            return Assessment("not-ready", conditions)
        }
        val room = reservation.assignments.first().roomId
        val version = requireNotNull(reservation.assignmentVersion)
        val condition = fresh("housekeeping", evidence.housekeeping)
        if (condition == null || condition.value.roomId != room) {
            if (condition != null) unknown("housekeeping", "room-mismatch")
            unknown("assignment", conditions.getValue("housekeeping").reasonCode!!)
        } else {
            val state = condition.value
            confirmed("assignment", if (state.outOfService) "out-of-service" else null, minOf(source.observedAt, condition.observedAt))
            val issue =
                when {
                    !state.cleaned -> "cleaning-incomplete"
                    !state.inspected -> "inspection-incomplete"
                    else -> null
                }
            confirmed("housekeeping", issue, condition.observedAt)
        }
        fresh("access", evidence.grants)?.let { grants ->
            val issue =
                when {
                    revoking -> "previous-grant-not-revoked"
                    grants.value.any { it.assignmentVersion != version && it.status != "revoked" } -> "previous-grant-not-revoked"
                    grants.value.any { it.roomId != room && it.status != "revoked" } -> "grant-room-mismatch"
                    grants.value.none { it.assignmentVersion == version && it.roomId == room && it.status == "active" } -> "grant-missing"
                    else -> null
                }
            confirmed("access", issue, grants.observedAt)
        }
        fresh("notice", evidence.notices)?.let { notices ->
            val sent =
                notices.value.any {
                    it.assignmentVersion == version && it.roomId == room && it.status == "succeeded" &&
                        it.noticeId != null && (expectedNotice == null || it.noticeId == expectedNotice) &&
                        it.dispatchedAt != null && it.dispatchedAt <= now
                }
            confirmed("notice", if (sent) null else "notice-missing", notices.observedAt)
        }
        return Assessment(if (conditions.values.all { it.status == "met" }) "ready" else "not-ready", conditions)
    }

    private fun assignmentProblem(
        reservation: Reservation,
        start: LocalDate,
    ): String? {
        val periods = reservation.assignments.sortedBy { it.startsOn }
        if (periods.isEmpty() || reservation.assignmentVersion == null) return "unassigned"
        val room = periods.first().roomId
        var cursor = start
        for (period in periods) {
            if (period.startsOn < cursor) return "overlapping-assignment"
            if (period.startsOn != cursor || period.endsOn <= cursor || period.roomId != room) return "partial-assignment"
            cursor = period.endsOn
        }
        if (cursor != reservation.checkOutDate) return "partial-assignment"
        if (reservation.overlaps.any { it.roomId == room && it.startsOn < cursor && it.endsOn > start }) return "overlapping-assignment"
        return null
    }
}
