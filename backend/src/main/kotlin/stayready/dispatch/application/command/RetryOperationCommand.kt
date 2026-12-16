package stayready.dispatch.application.command

import stayready.platform.application.bus.Command
import java.time.Instant

data class RetryOperationCommand(
    val key: String,
    val now: Instant,
) : Command<Boolean>
