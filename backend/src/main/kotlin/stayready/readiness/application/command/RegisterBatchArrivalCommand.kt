package stayready.readiness.application.command

import stayready.platform.application.bus.Command
import stayready.readiness.application.adapter.Arrival

data class RegisterBatchArrivalCommand(
    val propertyId: String,
    val checkId: String,
    val arrival: Arrival,
) : Command<StartCheckResult>
