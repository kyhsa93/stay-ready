package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import java.time.Instant

data class ClaimOperationCommand(
    val key: String,
    val prepare: (Attempt) -> Boolean,
    val currentTime: () -> Instant,
    val eligible: (Command) -> Boolean,
)
