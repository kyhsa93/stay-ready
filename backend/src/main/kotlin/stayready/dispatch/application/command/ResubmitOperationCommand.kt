package stayready.dispatch.application.command

import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchWork
import java.time.Instant

data class ResubmitOperationCommand(
    val work: DispatchWork,
    val now: Instant,
    val eligible: (Command) -> Boolean,
)
