package stayready.dispatch.application.query

fun interface ChangeOperationReadPort {
    fun find(
        propertyId: String,
        reservationId: String,
        changeId: String,
    ): List<ChangeOperation>
}
