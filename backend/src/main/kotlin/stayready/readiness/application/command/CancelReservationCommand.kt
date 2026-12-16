package stayready.readiness.application.command

import stayready.platform.application.bus.Command

data class CancelReservationCommand(
    val property: String,
    val reservation: String,
    val version: Long,
) : Command<Boolean>
