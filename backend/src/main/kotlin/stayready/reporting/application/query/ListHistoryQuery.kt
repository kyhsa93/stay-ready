package stayready.reporting.application.query

import stayready.platform.application.AccessScope

data class ListHistoryQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val cursor: String?,
    val limit: Int,
)
