package stayready

import org.springframework.jdbc.core.JdbcTemplate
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
import stayready.shared.cqrs.application.EventBus
import stayready.shared.transaction.application.Transactions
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
        events: EventBus,
    ) : this(ReadinessCaseRepositoryImpl(jdbc, events, JsonMapper()), tx)

    val finishBus = commandBusOf(FinishCheckCommandHandler(repository, tx))
    val assignment = commandBusOf(ReviseAssignmentProblemsCommandHandler(repository, tx))
    val housekeeping = commandBusOf(ReviseHousekeepingProblemsCommandHandler(repository, tx))

    fun starter(clock: Clock) = commandBusOf(StartCheckCommandHandler(repository, tx, clock))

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
        val applied = finishBus.execute(FinishCheckCommand(ticket, at, result))
        if (applied) effects()
        applied
    }
}
