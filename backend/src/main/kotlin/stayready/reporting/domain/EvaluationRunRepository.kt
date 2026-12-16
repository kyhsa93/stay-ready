package stayready.reporting.domain

interface EvaluationRunRepository {
    fun saveEvaluationRun(run: EvaluationRun)
}
