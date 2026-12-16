package stayready.dispatch.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class ListChangeOperationsQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val changeId: String,
) : Query<List<ChangeOperation>>
