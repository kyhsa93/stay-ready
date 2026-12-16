package stayready.change.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class RoomProposal(
    val id: String,
    val room: String,
    val version: Long,
    val checkIn: LocalDate,
    val checkOut: LocalDate,
    val proposedAt: Instant,
    val label: String = room,
    val status: String = "pending",
    val invalidationReason: String? = null,
) {
    init {
        require(id.isNotBlank() && room.isNotBlank() && version >= 0 && checkIn < checkOut)
        require(status in setOf("pending", "invalidated", "approved", "superseded"))
        require(status !in setOf("invalidated", "superseded") || !invalidationReason.isNullOrBlank())
    }

    internal fun invalidate(reason: String): RoomProposal {
        check(status == "pending")
        return copy(status = "invalidated", invalidationReason = reason)
    }
}

data class ProposalPlan(
    val additions: List<RoomProposal>,
    val invalidations: Map<String, String>,
    val blockedReason: String?,
)

class CandidateEvidence(
    val request: StayRequest,
    private val available: Availability?,
    private val inspections: Map<String, RoomInspection>,
) {
    private val policy = CandidatePolicy()

    fun eligibility(
        room: String,
        now: Instant,
    ) = policy.eligibility(request, room, available, inspections[room], now)

    internal fun plan(
        version: Long,
        pending: List<RoomProposal>,
        now: Instant,
    ): ProposalPlan {
        val selection = policy.select(request, available, inspections, now)
        val keep = mutableSetOf<String>()
        val invalidations = mutableMapOf<String, String>()
        for (proposal in pending) {
            when {
                proposal.version != version || proposal.checkIn != request.checkIn || proposal.checkOut != request.checkOut -> {
                    invalidations[proposal.id] = "reservation-changed"
                }

                eligibility(proposal.room, now) == Eligibility.INELIGIBLE -> {
                    invalidations[proposal.id] = "candidate-ineligible"
                }

                else -> {
                    keep.add(proposal.room)
                }
            }
        }
        val additions =
            selection.roomIds.filterNot(keep::contains).map { room ->
                val id = UUID.randomUUID().toString().replace("-", "")
                RoomProposal(id, room, version, request.checkIn, request.checkOut, now)
            }
        return ProposalPlan(additions, invalidations, selection.blockedReason)
    }
}
