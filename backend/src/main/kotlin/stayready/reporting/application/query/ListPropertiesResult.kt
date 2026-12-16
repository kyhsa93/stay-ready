package stayready.reporting.application.query

import com.fasterxml.jackson.annotation.JsonProperty

data class ListPropertiesResult(
    @get:JsonProperty("items") val properties: List<PropertySummary>,
    val nextCursor: String?,
)
