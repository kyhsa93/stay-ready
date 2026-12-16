package stayready.dispatch.application.command

import stayready.platform.application.bus.Command
import java.time.Instant
import stayready.dispatch.application.Command as OperationRequest

data class RefreshOperationCommand(
    val key: String,
    val request: OperationRequest,
    val now: Instant,
) : Command<Boolean>
