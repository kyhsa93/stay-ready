package stayready.readiness.application.query

fun interface ArrivalQuery {
    fun find(
        propertyId: String,
        reservationId: String,
    ): GetArrivalResult
}
