package stayready.change.application.command

import stayready.shared.cqrs.application.Command

data class ApproveRoomCommand(
    val property: String,
    val changeId: String,
    val proposalId: String,
    val expectedVersion: Long,
    val actor: String,
) : Command<ApproveRoomResult>
