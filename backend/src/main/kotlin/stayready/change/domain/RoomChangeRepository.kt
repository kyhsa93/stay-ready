package stayready.change.domain

interface RoomChangeRepository {
    fun findRoomChanges(
        property: String,
        reservation: String,
    ): List<RoomChange>

    fun findRoomChangeById(
        property: String,
        reservation: String,
        changeId: String,
    ): RoomChange?

    fun existsRoomChangeByProblemId(
        property: String,
        reservation: String,
        problemId: String,
    ): Boolean

    fun saveRoomChange(change: RoomChange): RoomChange
}
