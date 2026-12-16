package stayready.readiness.application.command

data class CancelReservationCommand(
    val property: String,
    val reservation: String,
    val version: Long,
)
