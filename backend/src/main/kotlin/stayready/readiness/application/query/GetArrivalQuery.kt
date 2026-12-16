package stayready.readiness.application.query

import stayready.platform.application.AccessScope
import stayready.platform.application.bus.Query

data class GetArrivalQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
) : Query<GetArrivalResult>
