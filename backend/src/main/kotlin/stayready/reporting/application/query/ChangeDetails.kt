package stayready.reporting.application.query

import java.time.Instant

data class ChangeProposal(
    val id: String,
    val roomId: String,
    val roomLabel: String,
    val expectedReservationVersion: Long,
    val status: String,
)

data class ChangeOperation(
    val kind: String,
    val status: String,
    val lastUpdatedAt: Instant,
)

data class ChangeDetail(
    val reservationId: String,
    val stage: String,
    val blockedReason: String?,
    val proposals: List<ChangeProposal>,
    val operations: List<ChangeOperation>,
)

fun interface ChangeDetails {
    fun find(
        propertyId: String,
        changeId: String,
    ): ChangeDetail
}
