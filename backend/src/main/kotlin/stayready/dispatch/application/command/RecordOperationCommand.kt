package stayready.dispatch.application.command

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Outcome
import stayready.shared.cqrs.application.Command

data class RecordOperationCommand(
    val attempt: Attempt,
    val outcome: Outcome,
) : Command<Boolean>
