package stayready.readiness.application.query

import stayready.platform.application.AccessScope

data class GetReadinessSummaryQuery(
    val scope: AccessScope,
    val propertyId: String,
)
