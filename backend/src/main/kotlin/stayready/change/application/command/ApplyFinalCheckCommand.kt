package stayready.change.application.command

import java.time.Instant

data class ApplyFinalCheckCommand(
    val property: String,
    val reservation: String,
    val checkId: String,
    val generation: Long,
    val assignment: Long,
    val noticeId: String,
    val verdict: String,
    val reasons: List<String>,
    val checkedAt: Instant,
)
