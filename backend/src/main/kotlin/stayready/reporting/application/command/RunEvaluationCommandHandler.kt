package stayready.reporting.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.Transactions
import stayready.reporting.domain.EvaluationPolicy
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RunEvaluationCommandHandler(
    private val store: EvaluationStore,
    private val tx: Transactions,
    private val clock: Clock,
) {
    fun execute(command: RunEvaluationCommand): String {
        require(listOf(command.runId, command.propertyId, command.comparisonId).all { it.isNotBlank() })
        val at = clock.instant()
        val result = EvaluationPolicy.evaluate(command.samples, command.problems, command.observations, command.method)
        return tx.write {
            store.save(command, result, at)
            command.runId
        }
    }
}
