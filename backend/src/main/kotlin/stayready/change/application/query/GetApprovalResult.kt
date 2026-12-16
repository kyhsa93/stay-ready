package stayready.change.application.query

import java.time.Instant

data class GetApprovalResult(
    val room: String,
    val expectedVersion: Long,
    val approvedAt: Instant,
)
