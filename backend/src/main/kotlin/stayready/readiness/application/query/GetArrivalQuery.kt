package stayready.readiness.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetArrivalQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
) : Query<GetArrivalResult>
