package stayready.change.application.query

fun interface RoomChangeReadPort {
    fun find(
        propertyId: String,
        changeId: String,
    ): RoomChangeOverview?
}
