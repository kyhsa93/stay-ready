package stayready.change.application.command

data class ApproveRoomCommand(
    val property: String,
    val changeId: String,
    val proposalId: String,
    val expectedVersion: Long,
    val actor: String,
)
