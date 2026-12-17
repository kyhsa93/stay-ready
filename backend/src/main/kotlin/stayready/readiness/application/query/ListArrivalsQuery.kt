package stayready.readiness.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class ListArrivalsQuery(
    val scope: AccessScope,
    val propertyId: String,
    val priority: String?,
    val readiness: String?,
    val cursor: String?,
    val limit: Int,
) : Query<ListArrivalsResult>
