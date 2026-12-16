package stayready.change.application.query

import stayready.platform.application.AccessScope

data class GetRoomChangeQuery(
    val scope: AccessScope,
    val propertyId: String,
    val changeId: String,
)
