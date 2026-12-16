package stayready.readiness.domain

import java.time.Instant
import java.time.ZoneId

data class CheckFindings(
    val noticeId: String?,
    val zone: ZoneId,
    val evidence: ReadinessEvidence,
    val assessment: Assessment,
) {
    internal val booking get() =
        evidence.reservation?.value?.takeIf {
            val condition = assessment.conditions.getValue("reservation")
            condition.status != "unknown" && condition.reasonCode != "invalid-period"
        }
    internal val room get() =
        evidence.reservation
            ?.value
            ?.assignments
            ?.firstOrNull()
            ?.roomId
    internal val arrivalDate get() = booking?.checkInAt?.atZone(zone)?.toLocalDate()

    internal fun observations(
        reservation: String,
        at: Instant,
    ) = assessment.conditions.map { (kind, condition) ->
        val source =
            when (kind) {
                "reservation", "assignment" -> evidence.reservation
                "housekeeping" -> evidence.housekeeping
                "access" -> evidence.grants
                "notice" -> evidence.notices
                else -> error(kind)
            }
        val sourceId = if (kind == "housekeeping") room else reservation
        val observedAt = if (condition.status == "unknown") source?.observedAt ?: at else requireNotNull(condition.lastConfirmedAt)
        ConditionRecord(
            kind,
            condition.status,
            condition.reasonCode,
            sourceId,
            source?.sourceVersion,
            observedAt,
            condition.lastConfirmedAt,
            source?.value,
        )
    }
}

internal data class ConditionRecord(
    val kind: String,
    val status: String,
    val reason: String?,
    val sourceId: String?,
    val version: Long?,
    val observedAt: Instant,
    val confirmedAt: Instant?,
    val evidence: Any?,
)
