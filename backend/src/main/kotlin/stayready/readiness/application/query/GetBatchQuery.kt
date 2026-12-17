package stayready.readiness.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetBatchQuery(
    val scope: AccessScope,
    val propertyId: String,
    val checkId: String,
) : Query<GetBatchResult>
