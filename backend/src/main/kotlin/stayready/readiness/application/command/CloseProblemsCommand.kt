package stayready.readiness.application.command

import java.time.Instant

data class CloseProblemsCommand(
    val property: String,
    val reservation: String,
    val at: Instant,
)
