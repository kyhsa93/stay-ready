package stayready.reporting.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class ListHistoryQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val cursor: String?,
    val limit: Int,
) : Query<ListHistoryResult>
