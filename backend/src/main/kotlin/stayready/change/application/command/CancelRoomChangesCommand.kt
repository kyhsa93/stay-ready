package stayready.change.application.command

import java.time.Instant

data class CancelRoomChangesCommand(
    val property: String,
    val reservation: String,
    val at: Instant,
)
