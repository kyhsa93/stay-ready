package stayready.change.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetRoomChangeQuery(
    val scope: AccessScope,
    val propertyId: String,
    val changeId: String,
) : Query<GetRoomChangeResult>
