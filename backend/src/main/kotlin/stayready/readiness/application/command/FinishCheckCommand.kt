package stayready.readiness.application.command

import stayready.readiness.domain.CheckFindings
import stayready.shared.cqrs.application.Command
import java.time.Instant

data class FinishCheckCommand(
    val ticket: CheckTicket,
    val at: Instant,
    val result: ExecuteCheckResult,
    val findings: CheckFindings? = null,
) : Command<Boolean>
