package stayready.change.application.command

import java.time.Instant

data class VerifyAssignmentCommand(
    val property: String,
    val reservation: String,
    val at: Instant,
)
