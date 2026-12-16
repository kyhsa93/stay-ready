package stayready.change.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class GetApprovalQuery(
    val scope: AccessScope,
    val propertyId: String,
    val changeId: String,
    val proposalId: String,
) : Query<GetApprovalResult>
