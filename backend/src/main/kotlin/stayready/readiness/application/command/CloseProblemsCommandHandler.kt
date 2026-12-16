package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.Transactions
import stayready.readiness.domain.ReadinessCaseRepository

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CloseProblemsCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val tx: Transactions,
) {
    fun execute(command: CloseProblemsCommand) =
        tx.write {
            val case = requireNotNull(cases.lockCaseWithProblems(command.property, command.reservation))
            case.closeProblems(command.at)
            cases.saveReadinessCase(case)
        }
}
