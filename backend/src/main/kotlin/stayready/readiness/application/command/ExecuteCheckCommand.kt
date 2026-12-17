package stayready.readiness.application.command

import stayready.shared.cqrs.application.Command

data class ExecuteCheckCommand(
    val id: String? = null,
) : Command<Boolean>
