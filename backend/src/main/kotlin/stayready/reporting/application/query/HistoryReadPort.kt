package stayready.reporting.application.query

interface HistoryReadPort {
    fun exists(
        propertyId: String,
        reservationId: String,
    ): Boolean

    fun page(
        propertyId: String,
        reservationId: String,
        after: Long?,
        size: Int,
    ): List<HistoryRecord>
}
