package stayready.reporting.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.reporting.domain.EvaluationRun
import stayready.reporting.domain.EvaluationRunRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RunEvaluationCommandHandler(
    private val runs: EvaluationRunRepository,
    private val tx: Transactions,
    private val clock: Clock,
) : CommandHandler<RunEvaluationCommand, String> {
    override fun execute(command: RunEvaluationCommand): String {
        val run =
            EvaluationRun.create(
                command.runId,
                command.propertyId,
                command.comparisonId,
                command.method,
                clock.instant(),
                command.samples,
                command.problems,
                command.observations,
            )
        return tx.write {
            runs.saveEvaluationRun(run)
            run.id
        }
    }
}
