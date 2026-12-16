package stayready.platform.domain

data class ReservationRef(
    val propertyId: String,
    val reservationId: String,
) {
    init {
        require(propertyId.isNotBlank() && reservationId.isNotBlank())
    }
}
