package stayready.delivery.application

import java.time.Instant

data class HistoryEntry(
    val propertyId: String,
    val reservationId: String,
    val occurredAt: Instant,
    val kind: String,
    val result: String,
    val reason: String? = null,
    val changeId: String? = null,
    val operationKey: String? = null,
) {
    init {
        require(kind.isNotBlank() && result.isNotBlank())
        require(reason == null || reason.isNotBlank())
    }
}

interface ReservationHistory {
    fun record(entry: HistoryEntry): Boolean

    fun recordAcceptedCheck(entry: HistoryEntry)
}
