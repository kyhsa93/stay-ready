package stayready.change.application.query

import org.springframework.stereotype.Component
import stayready.change.domain.CandidateEvidence
import stayready.change.domain.CandidatePolicy
import stayready.change.domain.StayRequest
import stayready.platform.application.HousekeepingSource
import java.time.Clock
import java.time.Instant

data class ProposalBasis(
    val changeId: String,
    val reservation: String,
    val version: Long,
    val arrivalRevision: Long,
    val changeRevision: Long,
    val request: StayRequest,
    val blockedReason: String?,
    val pending: Boolean,
)

interface ProposalQuery {
    fun reviews(at: Instant): List<ProposalBasis>

    fun lock(
        basis: ProposalBasis,
        at: Instant,
    ): Boolean
}

@Component
class CandidateLookup(
    private val pms: AvailabilitySource,
    private val housekeeping: HousekeepingSource,
    private val clock: Clock,
) {
    private val policy = CandidatePolicy()

    fun collect(
        request: StayRequest,
        onlyRoom: String? = null,
    ): CandidateEvidence {
        val available = pms.available(request)
        val inspections =
            policy
                .candidates(request, available, clock.instant())
                .filter { onlyRoom == null || it == onlyRoom }
                .mapNotNull { room ->
                    housekeeping.condition(request.propertyId, room)?.toInspection()?.let { room to it }
                }.toMap()
        return CandidateEvidence(request, available, inspections)
    }
}
