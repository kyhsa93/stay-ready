package stayready.change.application.command

import org.springframework.stereotype.Component
import stayready.change.application.adapter.AvailabilityAdapter
import stayready.change.domain.CandidateEvidence
import stayready.change.domain.CandidatePolicy
import stayready.change.domain.StayRequest
import stayready.platform.application.HousekeepingSource
import java.time.Clock

@Component
class FindCandidatesService(
    private val pms: AvailabilityAdapter,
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
