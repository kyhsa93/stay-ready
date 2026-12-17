package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.domain.ReadinessCaseRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CloseProblemsCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val tx: Transactions,
) : CommandHandler<CloseProblemsCommand, Unit> {
    override fun execute(command: CloseProblemsCommand) =
        tx.write {
            val case = requireNotNull(cases.lockCaseWithProblems(command.property, command.reservation))
            case.closeProblems(command.at)
            cases.saveReadinessCase(case)
        }
}
