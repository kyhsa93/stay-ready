package stayready.readiness.application.command

import stayready.readiness.application.adapter.GetReservationResult
import stayready.shared.http.application.Snapshot
import stayready.shared.integration.application.GrantRecord
import stayready.shared.integration.application.HousekeepingRecord
import stayready.shared.integration.application.NoticeRecord

sealed interface RefreshSourceResult {
    data object Versioned : RefreshSourceResult

    data class Booking(
        val current: GetReservationResult,
    ) : RefreshSourceResult

    data class Room(
        val current: HousekeepingRecord,
    ) : RefreshSourceResult

    data class Grants(
        val current: Snapshot.Complete<GrantRecord>,
    ) : RefreshSourceResult

    data class Notices(
        val current: Snapshot.Complete<NoticeRecord>,
    ) : RefreshSourceResult
}
