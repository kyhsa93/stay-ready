package stayready.readiness.application.query

import stayready.readiness.application.support.ConditionView
import java.time.Instant

data class GetArrivalResult(
    val reservationId: String,
    val roomId: String?,
    val checkInAt: Instant,
    val priority: String,
    val readiness: String,
    val reasonCodes: List<String>,
    val reservationVersion: Long,
    val lastCheckedAt: Instant?,
    val conditions: Map<String, ConditionView>,
    val recommendedAction: String?,
    val activeRoomChangeId: String?,
)
