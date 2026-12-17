package stayready.reporting.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class ListHistoryQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val cursor: String?,
    val limit: Int,
) : Query<ListHistoryResult>
