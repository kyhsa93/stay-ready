package stayready.readiness.application.command

import stayready.shared.cqrs.application.Command

data class ExecuteBatchCommand(
    val propertyId: String,
    val checkId: String,
) : Command<Boolean>
