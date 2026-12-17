package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.domain.OpenProblem
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReviseAssignmentProblemsCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val tx: Transactions,
) : CommandHandler<ReviseAssignmentProblemsCommand, OpenProblem?> {
    override fun execute(command: ReviseAssignmentProblemsCommand): OpenProblem? =
        tx
            .write {
                val check = command.check
                val ticket = check.work.ticket
                val case = requireNotNull(cases.lockCaseWithProblems(ticket.property, ticket.reservation))
                val problem = case.reviseAssignment(ticket.generation, check.assessment, check.evidence, check.at)
                cases.saveReadinessCase(case)
                listOfNotNull(problem)
            }.singleOrNull()
}
