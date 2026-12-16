package stayready.change.application.query

import java.time.Instant

interface ProposalQuery {
    fun reviews(at: Instant): List<ProposalBasis>

    fun lock(
        basis: ProposalBasis,
        at: Instant,
    ): Boolean
}
