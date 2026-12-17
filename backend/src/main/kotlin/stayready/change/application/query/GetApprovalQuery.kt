package stayready.change.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetApprovalQuery(
    val scope: AccessScope,
    val propertyId: String,
    val changeId: String,
    val proposalId: String,
) : Query<GetApprovalResult>
