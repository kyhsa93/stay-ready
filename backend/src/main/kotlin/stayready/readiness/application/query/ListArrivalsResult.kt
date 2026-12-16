package stayready.readiness.application.query

import com.fasterxml.jackson.annotation.JsonProperty

data class ListArrivalsResult(
    @get:JsonProperty("items") val arrivals: List<DailyArrivalStatus>,
    val nextCursor: String?,
)
