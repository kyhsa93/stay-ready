package stayready.readiness.application.query

import java.time.Instant

data class StoredArrivalDetails(
    val reservationId: String,
    val roomId: String?,
    val checkInAt: Instant,
    val readiness: String,
    val reservationVersion: Long,
    val lastCheckedAt: Instant?,
    val observations: Map<String, StoredObservation>,
    val activeRoomChangeId: String?,
    val blockedReason: String?,
    val asOf: Instant,
) {
    fun result(): GetArrivalResult {
        val assessment = CurrentAssessment.from(observations, readiness == "ready", roomId != null, checkInAt, asOf, blockedReason)
        return GetArrivalResult(
            reservationId,
            roomId,
            checkInAt,
            assessment.priority,
            assessment.readiness,
            assessment.reasonCodes,
            reservationVersion,
            lastCheckedAt,
            assessment.conditions,
            assessment.recommendedAction,
            activeRoomChangeId,
        )
    }
}
