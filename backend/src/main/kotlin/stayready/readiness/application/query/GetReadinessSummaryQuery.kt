package stayready.readiness.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetReadinessSummaryQuery(
    val scope: AccessScope,
    val propertyId: String,
) : Query<GetReadinessSummaryResult>
