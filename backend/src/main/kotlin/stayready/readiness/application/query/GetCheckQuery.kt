package stayready.readiness.application.query

import stayready.shared.cqrs.application.Query
import stayready.shared.security.application.AccessScope

data class GetCheckQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val checkId: String,
) : Query<GetCheckResult>
