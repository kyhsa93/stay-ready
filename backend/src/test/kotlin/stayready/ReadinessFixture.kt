package stayready

import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import stayready.platform.application.Transactions
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.ExecuteCheckResult
import stayready.readiness.application.command.FinishCheckCommand
import stayready.readiness.application.command.FinishCheckCommandHandler
import stayready.readiness.application.command.ReviseAssignmentProblemsCommandHandler
import stayready.readiness.application.command.ReviseHousekeepingProblemsCommandHandler
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckCommandHandler
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.readiness.infrastructure.persistence.ReadinessCaseRepositoryImpl
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

internal class ReadinessFixture(
    private val repository: ReadinessCaseRepository,
    private val tx: Transactions,
) {
    constructor(
        jdbc: JdbcTemplate,
        tx: Transactions,
        events: ApplicationEventPublisher,
    ) : this(ReadinessCaseRepositoryImpl(jdbc, events, JsonMapper()), tx)

    val finishHandler = FinishCheckCommandHandler(repository, tx)
    val assignment = ReviseAssignmentProblemsCommandHandler(repository, tx)
    val housekeeping = ReviseHousekeepingProblemsCommandHandler(repository, tx)

    fun starter(clock: Clock) = StartCheckCommandHandler(repository, tx, clock)

    fun start(
        command: StartCheckCommand,
        at: Instant,
    ) = starter(Clock.systemUTC()).execute(command.copy(requestedAt = at))

    fun finish(
        ticket: CheckTicket,
        at: Instant,
        result: ExecuteCheckResult,
        effects: () -> Unit,
    ) = tx.write {
        val applied = finishHandler.execute(FinishCheckCommand(ticket, at, result))
        if (applied) effects()
        applied
    }
}
