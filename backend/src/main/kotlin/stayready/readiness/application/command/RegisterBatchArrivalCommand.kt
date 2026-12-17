package stayready.readiness.application.command

import stayready.readiness.application.adapter.Arrival
import stayready.shared.cqrs.application.Command

data class RegisterBatchArrivalCommand(
    val propertyId: String,
    val checkId: String,
    val arrival: Arrival,
) : Command<StartCheckResult>
