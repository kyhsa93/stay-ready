package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.DispatchWork
import stayready.platform.application.bus.Command
import java.time.Instant
import stayready.dispatch.application.Command as OperationRequest

data class ClaimOperationCommand(
    val key: String,
    val prepare: (Attempt) -> Boolean,
    val currentTime: () -> Instant,
    val eligible: (OperationRequest) -> Boolean,
) : Command<DispatchWork?>
