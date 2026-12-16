package stayready.readiness.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class ListArrivalsQuery(
    val scope: AccessScope,
    val propertyId: String,
    val priority: String?,
    val readiness: String?,
    val cursor: String?,
    val limit: Int,
) : Query<ListArrivalsResult>
