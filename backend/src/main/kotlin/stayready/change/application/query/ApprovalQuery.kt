package stayready.change.application.query

import stayready.change.domain.StayRequest
import java.time.Instant

data class ApprovalTarget(
    val reservation: String,
    val room: String,
    val expectedVersion: Long,
    val version: Long,
    val cancelled: Boolean,
    val stay: StayRequest,
    val timeZone: String,
    val approvedAt: Instant?,
    val pending: Boolean,
)

interface ApprovalQuery {
    fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ): ApprovalTarget?
}
