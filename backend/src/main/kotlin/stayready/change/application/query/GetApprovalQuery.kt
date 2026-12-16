package stayready.change.application.query

import stayready.platform.application.AccessScope

data class GetApprovalQuery(
    val scope: AccessScope,
    val propertyId: String,
    val changeId: String,
    val proposalId: String,
)
