package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt
import stayready.platform.application.bus.Command
import java.time.Instant
import stayready.dispatch.application.Command as OperationRequest

data class HandoffOperationCommand(
    val key: String,
    val now: Instant,
    val eligible: (OperationRequest) -> Boolean,
) : Command<Attempt?>
