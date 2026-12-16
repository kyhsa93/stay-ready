package stayready.reporting.application.query

data class EvaluationComparison(
    val exceptionFraction: Double,
    val reviewSeconds: Long,
    val method: String,
    val metrics: Map<String, EvaluationMetric>,
)
