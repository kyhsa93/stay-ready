package stayready.reporting.application

import stayready.readiness.application.ConditionView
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
