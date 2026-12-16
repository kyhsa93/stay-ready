package stayready.change.application.query

data class RoomChangeOverview(
    val reservationId: String,
    val stage: String,
    val blockedReason: String?,
    val proposals: List<ChangeProposal>,
)
