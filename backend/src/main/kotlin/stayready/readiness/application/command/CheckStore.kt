package stayready.readiness.application.command

import java.time.Instant

interface CheckStore {
    fun start(
        request: StartCheckCommand,
        at: Instant,
    ): StartCheckResult

    fun finish(
        ticket: CheckTicket,
        at: Instant,
        result: ExecuteCheckResult,
        saveObservationsAndEffects: () -> Unit,
    ): Boolean
}
