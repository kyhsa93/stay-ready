package stayready.change.application.command

import stayready.platform.application.bus.Command

data class ApproveRoomCommand(
    val property: String,
    val changeId: String,
    val proposalId: String,
    val expectedVersion: Long,
    val actor: String,
) : Command<ApproveRoomResult>
