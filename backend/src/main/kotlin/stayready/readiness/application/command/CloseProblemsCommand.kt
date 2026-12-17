package stayready.readiness.application.command

import stayready.shared.cqrs.application.Command
import java.time.Instant

data class CloseProblemsCommand(
    val property: String,
    val reservation: String,
    val at: Instant,
) : Command<Unit>
