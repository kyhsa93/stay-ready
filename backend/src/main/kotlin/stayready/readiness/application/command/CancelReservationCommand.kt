package stayready.readiness.application.command

import stayready.shared.cqrs.application.Command

data class CancelReservationCommand(
    val property: String,
    val reservation: String,
    val version: Long,
) : Command<Boolean>
