package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Outcome
import stayready.platform.application.bus.Command

data class RecordOperationCommand(
    val attempt: Attempt,
    val outcome: Outcome,
) : Command<Boolean>
