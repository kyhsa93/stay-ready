package stayready.readiness.application.command

import stayready.platform.application.bus.Command

data class ExecuteBatchCommand(
    val propertyId: String,
    val checkId: String,
) : Command<Boolean>
