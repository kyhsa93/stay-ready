package stayready.shared.arrival.application

interface ArrivalLock {
    fun <T : Any> withArrivalLock(
        propertyId: String,
        reservationId: String,
        block: () -> T,
    ): T?
}
