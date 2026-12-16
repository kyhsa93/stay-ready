package stayready.change.domain

import java.time.Instant

data class Approval(
    val proposalId: String,
    val actor: String,
    val at: Instant,
)

enum class Refusal(
    val code: String,
) {
    CANCELLED("reservation-cancelled"),
    CHANGED("reservation-version-changed"),
    UNAVAILABLE("proposal-unavailable"),
    CONFLICT("approval-conflict"),
    UNKNOWN("source-unavailable"),
}

data class ApprovalEvidence(
    val version: Long,
    val cancelled: Boolean,
    val observedAt: Instant,
    val stay: StayRequest,
    val candidates: CandidateEvidence?,
) {
    fun refusal(
        proposal: RoomProposal,
        local: StayRequest,
        at: Instant,
    ): Refusal? =
        when {
            observedAt > at || observedAt <= at.minusSeconds(120) -> {
                Refusal.UNKNOWN
            }

            cancelled -> {
                Refusal.CANCELLED
            }

            version != proposal.version || stay != local -> {
                Refusal.CHANGED
            }

            else -> {
                when (candidates?.eligibility(proposal.room, at)) {
                    Eligibility.ELIGIBLE -> null
                    Eligibility.INELIGIBLE -> Refusal.UNAVAILABLE
                    else -> Refusal.UNKNOWN
                }
            }
        }
}
