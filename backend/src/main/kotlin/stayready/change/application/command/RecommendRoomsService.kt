package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecommendRoomsService(
    private val publish: PublishProposalsService,
    private val store: ProposalState,
    private val lookup: FindCandidatesService,
    private val clock: Clock,
) {
    fun runNext() = store.reviews(clock.instant()).any { !it.pending && it.blockedReason == null && refresh(it) }

    fun refreshAll() = store.reviews(clock.instant()).count { refresh(it) }

    fun refresh(changeId: String) = store.reviews(clock.instant()).firstOrNull { it.changeId == changeId }?.let { refresh(it) } ?: false

    private fun refresh(basis: ProposalBasis): Boolean {
        val evidence = lookup.collect(basis.request)
        return publish.execute(PublishProposalsCommand(basis, evidence))
    }
}
