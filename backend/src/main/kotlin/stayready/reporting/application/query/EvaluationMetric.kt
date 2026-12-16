package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonProperty

data class EvaluationMetric(
    val numerator: Double,
    val denominator: Long,
    @get:JsonProperty("value") val ratio: Double?,
)
