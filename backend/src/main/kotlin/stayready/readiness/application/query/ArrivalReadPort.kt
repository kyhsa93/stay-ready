package stayready.readiness.application.query

fun interface ArrivalReadPort {
    fun find(
        propertyId: String,
        reservationId: String,
    ): StoredArrivalDetails
}
