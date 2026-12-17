package stayready.readiness.application.query

import java.time.Instant

data class StoredDailyArrival(
    val id: String,
    val checkIn: Instant,
    val roomId: String?,
    val readiness: String,
    val priority: String,
    val checked: Boolean,
    val blockedReason: String?,
    val observations: Map<String, StoredObservation>,
) {
    fun status(now: Instant): DailyArrivalStatus {
        if (!checked) return DailyArrivalStatus(id, checkIn, roomId, readiness, priority, emptyList())
        val assessment = CurrentAssessment.from(observations, readiness == "ready", roomId != null, checkIn, now, blockedReason)
        return DailyArrivalStatus(id, checkIn, roomId, assessment.readiness, assessment.priority, assessment.reasonCodes)
    }
}
