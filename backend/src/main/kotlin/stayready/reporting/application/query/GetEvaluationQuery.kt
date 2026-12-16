package stayready.reporting.application.query

import stayready.platform.application.AccessScope

data class GetEvaluationQuery(
    val scope: AccessScope,
    val runId: String,
)
