package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonProperty

data class ListHistoryResult(
    @get:JsonProperty("items") val entries: List<HistoryItem>,
    val nextCursor: String?,
)
