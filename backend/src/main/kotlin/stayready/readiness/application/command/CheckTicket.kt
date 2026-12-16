package stayready.readiness.application.command

data class CheckTicket(
    val id: String,
    val property: String,
    val reservation: String,
    val generation: Long,
    val reservationVersion: Long,
    val assignmentVersion: Long?,
)
