package stayready.readiness.application.command

import stayready.readiness.domain.CheckFindings
import java.time.Instant

data class FinishCheckCommand(
    val ticket: CheckTicket,
    val at: Instant,
    val result: ExecuteCheckResult,
    val findings: CheckFindings? = null,
)
