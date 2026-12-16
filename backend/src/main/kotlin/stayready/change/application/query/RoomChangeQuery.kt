package stayready.change.application.query

fun interface RoomChangeQuery {
    fun find(
        propertyId: String,
        changeId: String,
    ): GetRoomChangeResult
}
