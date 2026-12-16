package stayready.change.application.command

data class FaultRevocation(
    val property: String,
    val reservation: String,
    val changeId: String,
    val room: String,
    val assignmentVersion: Long,
    val generation: Long,
)
