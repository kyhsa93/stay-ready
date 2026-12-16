package stayready.change.application.command

import java.time.Instant

interface ProposalState {
    fun reviews(at: Instant): List<ProposalBasis>

    fun lock(
        basis: ProposalBasis,
        at: Instant,
    ): Boolean
}
