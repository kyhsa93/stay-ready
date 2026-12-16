package stayready.change.application.command

import stayready.platform.application.bus.Command
import java.time.Instant

data class CancelRoomChangesCommand(
    val property: String,
    val reservation: String,
    val at: Instant,
) : Command<Unit>
