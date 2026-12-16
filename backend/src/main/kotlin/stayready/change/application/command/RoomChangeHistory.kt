package stayready.change.application.command

import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import java.time.Instant

internal fun RoomChangeRepository.saveWithHistory(
    change: RoomChange,
    history: ReservationHistory,
    at: Instant,
) {
    saveRoomChange(change)
    history.record(
        HistoryEntry(change.property, change.reservation, at, "room-change", change.stage.code, change.blockedReason, change.id),
    )
}
