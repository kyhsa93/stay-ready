package stayready.dispatch.application.query

import stayready.platform.application.AccessScope

data class ListChangeOperationsQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val changeId: String,
)
