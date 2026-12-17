package stayready.dispatch.application.command

import stayready.shared.cqrs.application.Command
import java.time.Instant

data class RetryOperationCommand(
    val key: String,
    val now: Instant,
) : Command<Boolean>
