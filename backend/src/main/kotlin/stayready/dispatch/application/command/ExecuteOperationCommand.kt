package stayready.dispatch.application.command

import stayready.platform.application.bus.Command

data class ExecuteOperationCommand(
    val key: String? = null,
    val probe: Boolean = false,
) : Command<Boolean>
