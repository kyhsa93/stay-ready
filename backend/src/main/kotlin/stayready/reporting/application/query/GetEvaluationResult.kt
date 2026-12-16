package stayready.reporting.application.query

data class GetEvaluationResult(
    val runId: String,
    val sampleSize: Long,
    val comparisons: List<EvaluationComparison>,
    val cases: List<EvaluationCase>,
)
