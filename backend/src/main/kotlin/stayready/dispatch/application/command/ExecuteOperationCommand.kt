package stayready.dispatch.application.command

import stayready.shared.cqrs.application.Command

data class ExecuteOperationCommand(
    val key: String? = null,
    val probe: Boolean = false,
) : Command<Boolean>
