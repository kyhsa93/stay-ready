package stayready.change.application.command

import stayready.change.domain.GrantReview
import java.time.LocalDate
import java.time.ZoneId

data class RecoveryPlan(
    val review: GrantReview,
    val reservationVersion: Long,
    val start: LocalDate,
    val end: LocalDate,
    val zone: ZoneId,
    val recovered: Boolean,
    val inspected: Boolean,
    val revocations: Map<String, String>,
    val openChanges: Set<String> = emptySet(),
) {
    fun payload() = AccessPreparation(review, start, end, false, null, null).payload()

    val cleared get() = recovered && inspected && revocations.isNotEmpty() && revocations.values.all { it == "succeeded" }
}
