package stayready.change.application.event

import stayready.platform.application.bus.Event
import java.time.Instant

data class ReadinessCheckCompletedEvent(
    val propertyId: String,
    val reservationId: String,
    val checkId: String,
    val checkGeneration: Long,
    val assignmentVersion: Long,
    val noticeId: String,
    val readiness: String,
    val reasonCodes: List<String>,
    val checkedAt: Instant,
) : Event
