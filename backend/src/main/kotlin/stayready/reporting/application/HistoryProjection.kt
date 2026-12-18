package stayready.reporting.application

import java.time.Instant

data class HistoryRow(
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

interface HistoryProjection {
    fun linkRoom(
        property: String,
        eventId: String,
        at: Instant,
    )

    fun record(entry: HistoryRow): Boolean

    fun appendCheck(
        entry: HistoryRow,
        skipUnchanged: Boolean,
    )
}
