package stayready.dispatch.application.command

import stayready.dispatch.application.Outcome
import stayready.platform.application.bus.Command
import java.time.Instant

data class CompleteOperationCommand(
    val key: String,
    val number: Long,
    val outcome: Outcome,
    val now: Instant,
) : Command<Boolean>
