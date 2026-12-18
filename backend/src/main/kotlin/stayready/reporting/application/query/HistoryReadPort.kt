package stayready.reporting.application.query

interface HistoryReadPort {
    fun exists(
        propertyId: String,
        reservationId: String,
    ): Boolean

    fun page(
        propertyId: String,
        reservationId: String,
        after: String?,
        size: Int,
    ): List<HistoryRecord>
}
