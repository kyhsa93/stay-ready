package stayready.change.application.command

import stayready.change.domain.GrantReview
import stayready.platform.application.bus.Command
import java.time.Instant

data class PrepareRoomAccessCommand(
    val review: GrantReview,
    val at: Instant,
) : Command<Boolean>
