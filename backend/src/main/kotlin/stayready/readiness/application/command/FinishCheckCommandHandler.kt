package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.domain.CheckDecision
import stayready.readiness.domain.CheckIdentity
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class FinishCheckCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val tx: Transactions,
) : CommandHandler<FinishCheckCommand, Boolean> {
    override fun execute(command: FinishCheckCommand): Boolean =
        tx.write {
            val (ticket, at, result, findings) = command
            val (id, property, reservation, generation) = ticket
            val case = cases.lockCase(property, reservation) ?: return@write false
            val status = cases.lockStatus(property, reservation, id, generation)
            val next = cases.findCheckByGeneration(property, reservation, generation + 1)
            val identity = CheckIdentity(id, generation, ticket.reservationVersion, ticket.assignmentVersion)
            val decision =
                when (result) {
                    is ExecuteCheckResult.Failed -> CheckDecision(null, null, result.code)
                    is ExecuteCheckResult.Verdict -> CheckDecision(result.readiness, result.priority, result.reason, findings)
                }
            val applied = case.finish(identity, status, next, at, decision)
            if (case.finished != null) cases.saveReadinessCase(case)
            applied
        }
}
