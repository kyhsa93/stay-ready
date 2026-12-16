package stayready.reporting.application.query

import java.time.Instant

data class EvaluationCase(
    val kind: String,
    val reservationId: String,
    val problemId: String?,
    val noticeId: String?,
    val occurredAt: Instant,
    val expected: String,
    val observed: String,
)
