package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.Transactions
import stayready.platform.application.bus.CommandHandler
import stayready.readiness.domain.OpenProblem
import stayready.readiness.domain.ReadinessCaseRepository

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReviseHousekeepingProblemsCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val tx: Transactions,
) : CommandHandler<ReviseHousekeepingProblemsCommand, OpenProblem?> {
    override fun execute(command: ReviseHousekeepingProblemsCommand): OpenProblem? =
        tx
            .write {
                val check = command.check
                val ticket = check.work.ticket
                val case = requireNotNull(cases.lockCaseWithProblems(ticket.property, ticket.reservation))
                val problem = case.reviseHousekeeping(ticket.generation, check.assessment, check.evidence, check.at)
                cases.saveReadinessCase(case)
                listOfNotNull(problem)
            }.singleOrNull()
}
