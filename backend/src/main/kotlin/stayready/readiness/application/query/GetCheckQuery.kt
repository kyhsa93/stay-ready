package stayready.readiness.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class GetCheckQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
    val checkId: String,
) : Query<GetCheckResult>
