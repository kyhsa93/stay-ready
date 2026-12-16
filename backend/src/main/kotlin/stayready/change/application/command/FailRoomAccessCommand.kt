package stayready.change.application.command

import stayready.platform.application.bus.Command
import java.time.Instant

data class FailRoomAccessCommand(
    val property: String,
    val reservation: String,
    val changeId: String,
    val version: Long,
    val room: String,
    val reason: String,
    val at: Instant,
) : Command<Unit>
