package stayready.reporting.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetEvaluationQuery(
    val scope: AccessScope,
    val runId: String,
) : Query<GetEvaluationResult>
