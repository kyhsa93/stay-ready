package stayready.readiness.application.query

import java.time.Instant
import java.time.LocalDate

data class GetReadinessSummaryResult(
    val localDate: LocalDate,
    val asOf: Instant,
    val total: Int,
    val ready: Int,
    val notReady: Int,
    val urgent: Int,
)
