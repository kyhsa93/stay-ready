package stayready.reporting.application.query

data class ChangeProposal(
    val id: String,
    val roomId: String,
    val roomLabel: String,
    val expectedReservationVersion: Long,
    val status: String,
)
