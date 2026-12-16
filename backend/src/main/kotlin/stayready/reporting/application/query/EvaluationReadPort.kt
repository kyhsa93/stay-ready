package stayready.reporting.application.query

interface EvaluationReadPort {
    fun properties(runId: String): List<String>

    fun sampleSize(runId: String): Long?

    fun comparisons(runId: String): List<EvaluationComparison>

    fun cases(runId: String): List<EvaluationCase>
}
