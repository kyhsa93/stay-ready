package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Outcome

data class RecordOperationCommand(
    val attempt: Attempt,
    val outcome: Outcome,
)
