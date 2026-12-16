package stayready.change.domain

data class RoomChangeFindQuery(
    val property: String,
    val reservation: String,
    val problemId: String? = null,
    val changeId: String? = null,
)

interface RoomChangeRepository {
    fun findRoomChanges(query: RoomChangeFindQuery): List<RoomChange>

    fun saveRoomChange(change: RoomChange): RoomChange
}
