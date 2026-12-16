package stayready.readiness.application.query

import stayready.platform.application.AccessScope

data class GetBatchQuery(
    val scope: AccessScope,
    val propertyId: String,
    val checkId: String,
)
