package stayready.change.application.query

import stayready.dispatch.application.query.ChangeOperation

data class GetRoomChangeResult(
    val reservationId: String,
    val stage: String,
    val blockedReason: String?,
    val proposals: List<ChangeProposal>,
    val operations: List<ChangeOperation>,
)
