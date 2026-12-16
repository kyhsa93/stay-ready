package stayready.reporting.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class GetEvaluationQuery(
    val scope: AccessScope,
    val runId: String,
) : Query<GetEvaluationResult>
