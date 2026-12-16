package stayready.change.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.ProposalBasis
import stayready.change.application.command.ProposalState
import stayready.change.application.command.PublishProposalsCommand
import stayready.change.application.command.PublishProposalsCommandHandler
import stayready.change.application.support.CandidateEvidenceCollector
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ProposalRefreshWorker(
    private val publish: PublishProposalsCommandHandler,
    private val store: ProposalState,
    private val lookup: CandidateEvidenceCollector,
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
