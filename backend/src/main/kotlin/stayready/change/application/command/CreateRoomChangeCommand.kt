package stayready.change.application.command

data class CreateRoomChangeCommand(
    val property: String,
    val reservation: String,
    val version: Long,
    val problemId: String,
    val room: String?,
    val reason: String,
)
