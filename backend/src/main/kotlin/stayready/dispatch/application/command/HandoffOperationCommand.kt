package stayready.dispatch.application.command

import stayready.dispatch.application.Command
import java.time.Instant

data class HandoffOperationCommand(
    val key: String,
    val now: Instant,
    val eligible: (Command) -> Boolean,
)
