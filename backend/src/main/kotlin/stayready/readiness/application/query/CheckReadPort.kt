package stayready.readiness.application.query

interface CheckReadPort {
    fun find(
        propertyId: String,
        reservationId: String,
        checkId: String,
    ): GetCheckResult
}
