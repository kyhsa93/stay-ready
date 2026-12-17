package stayready.dispatch.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class ListChangeOperationsQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val changeId: String,
) : Query<List<ChangeOperation>>
