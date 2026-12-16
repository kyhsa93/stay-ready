package stayready.reporting.domain

import java.time.Instant

class EvaluationRun private constructor(
    val id: String,
    val propertyId: String,
    val comparisonId: String,
    val method: String,
    val startedAt: Instant,
    val samples: List<ReviewSample>,
    val result: Evaluation,
) {
    companion object {
        fun create(
            id: String,
            propertyId: String,
            comparisonId: String,
            method: String,
            startedAt: Instant,
            samples: List<ReviewSample>,
            problems: List<ReferenceProblem>,
            observations: List<ReviewObservation>,
        ): EvaluationRun {
            require(id.isNotBlank() && propertyId.isNotBlank() && comparisonId.isNotBlank())
            val snapshot = samples.map { it.copy(readinessChanges = it.readinessChanges.toList()) }
            val result = EvaluationPolicy.evaluate(snapshot, problems, observations, method)
            return EvaluationRun(id, propertyId, comparisonId, method, startedAt, snapshot, result)
        }
    }
}
