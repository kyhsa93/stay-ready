package stayready.reporting.application.command

import stayready.reporting.domain.Evaluation
import java.time.Instant

fun interface EvaluationStore {
    fun save(
        command: RunEvaluationCommand,
        evaluation: Evaluation,
        at: Instant,
    )
}
