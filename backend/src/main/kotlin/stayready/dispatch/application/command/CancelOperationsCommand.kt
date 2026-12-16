package stayready.dispatch.application.command

import stayready.platform.application.bus.Command
import java.time.Instant

data class CancelOperationsCommand(
    val property: String,
    val reservation: String,
    val now: Instant,
) : Command<Int>
