package stayready.readiness.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class GetReadinessSummaryQuery(
    val scope: AccessScope,
    val propertyId: String,
) : Query<GetReadinessSummaryResult>
