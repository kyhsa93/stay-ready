package stayready.reporting.application.query

import stayready.readiness.application.query.ConditionView
import java.time.Instant

data class ArrivalDetail(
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

fun interface ArrivalDetails {
    fun find(
        propertyId: String,
        reservationId: String,
    ): ArrivalDetail
}
