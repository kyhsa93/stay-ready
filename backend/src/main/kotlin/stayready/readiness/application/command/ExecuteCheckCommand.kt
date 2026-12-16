package stayready.readiness.application.command

import stayready.platform.application.bus.Command

data class ExecuteCheckCommand(
    val id: String? = null,
) : Command<Boolean>
