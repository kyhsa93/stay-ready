package stayready.change.application.event

import stayready.platform.application.bus.Event

data class AssignmentProblemIdentifiedEvent(
    val propertyId: String,
    val reservationId: String,
    val reservationVersion: Long,
    val problemId: String,
    val roomId: String?,
    val reasonCode: String,
) : Event
