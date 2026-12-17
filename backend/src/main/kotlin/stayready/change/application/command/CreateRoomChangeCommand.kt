package stayready.change.application.command

import stayready.shared.cqrs.application.Command

data class CreateRoomChangeCommand(
    val property: String,
    val reservation: String,
    val version: Long,
    val problemId: String,
    val room: String?,
    val reason: String,
) : Command<Unit>
