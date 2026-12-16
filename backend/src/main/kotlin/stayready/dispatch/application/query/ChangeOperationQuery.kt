package stayready.dispatch.application.query

fun interface ChangeOperationQuery {
    fun find(
        propertyId: String,
        reservationId: String,
        changeId: String,
    ): List<ChangeOperation>
}
