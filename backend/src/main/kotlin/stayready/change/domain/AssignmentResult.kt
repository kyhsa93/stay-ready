package stayready.change.domain

sealed interface AssignmentResult {
    data class Confirmed(
        val version: Long,
    ) : AssignmentResult

    data class Held(
        val reason: String,
    ) : AssignmentResult

    data object Conflict : AssignmentResult
}

data class AssignmentBasis(
    val reservationVersion: Long,
    val version: Long?,
    val room: String?,
    val cancelled: Boolean,
    val samePeriod: Boolean,
) {
    fun confirm(
        proposal: RoomProposal,
        newReservationVersion: Long,
        newAssignmentVersion: Long,
    ): AssignmentResult {
        val newer = reservationVersion == proposal.version && (version == null || newAssignmentVersion > version)
        val projected = reservationVersion >= newReservationVersion && version == newAssignmentVersion && room == proposal.room
        return if (samePeriod && newReservationVersion > proposal.version && (newer || projected)) {
            AssignmentResult.Confirmed(newAssignmentVersion)
        } else {
            AssignmentResult.Held("assignment-superseded")
        }
    }
}
