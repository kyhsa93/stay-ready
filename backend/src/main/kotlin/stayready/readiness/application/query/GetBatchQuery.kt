package stayready.readiness.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class GetBatchQuery(
    val scope: AccessScope,
    val propertyId: String,
    val checkId: String,
) : Query<GetBatchResult>
