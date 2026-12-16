package stayready.reporting.application.query

data class GetRoomChangeResult(
    val reservationId: String,
    val stage: String,
    val blockedReason: String?,
    val proposals: List<ChangeProposal>,
    val operations: List<ChangeOperation>,
)
