package stayready.readiness.application.query

import stayready.platform.application.AccessScope

data class GetArrivalQuery(
    val scope: AccessScope,
    val propertyId: String,
    val reservationId: String,
)
