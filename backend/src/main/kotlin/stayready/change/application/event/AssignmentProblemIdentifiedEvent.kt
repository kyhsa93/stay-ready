package stayready.change.application.event

data class AssignmentProblemIdentifiedEvent(
    val propertyId: String,
    val reservationId: String,
    val reservationVersion: Long,
    val problemId: String,
    val roomId: String?,
    val reasonCode: String,
)
