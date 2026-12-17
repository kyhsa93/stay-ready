package stayready.change.application.command

import stayready.change.domain.GrantReview

interface RevocationState {
    fun confirmedAssignments(
        after: String? = null,
        changeId: String? = null,
    ): List<GrantReview>

    fun existing(review: GrantReview): Set<Pair<Long, String>>
}
