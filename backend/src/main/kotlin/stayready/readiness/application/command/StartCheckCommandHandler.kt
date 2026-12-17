package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.domain.CheckRequest
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class StartCheckCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val tx: Transactions,
    private val clock: Clock,
) : CommandHandler<StartCheckCommand, StartCheckResult> {
    override fun execute(command: StartCheckCommand): StartCheckResult =
        tx.write {
            val (property, reservation, trigger, key) = command
            val request = CheckRequest(trigger, key, command.noticeId, command.assignmentVersion, command.batchId)
            val case = cases.lockCase(property, reservation) ?: return@write StartCheckResult.Ineligible
            val previous =
                key?.let { cases.findManualCheck(property, reservation, it) }
                    ?: request.scheduledId(property, reservation)?.let { cases.findScheduledCheck(property, reservation, it) }
            val window = if (key != null && previous == null) cases.findWindow(property, reservation) else null
            val id =
                case.start(request, command.requestedAt ?: clock.instant(), previous, window) ?: return@write StartCheckResult.Ineligible
            val ticket = case.pending?.identity ?: return@write StartCheckResult.Replay(id)
            cases.saveReadinessCase(case)
            StartCheckResult.Started(CheckTicket(id, property, reservation, ticket.generation, ticket.version, ticket.assignment))
        }
}
