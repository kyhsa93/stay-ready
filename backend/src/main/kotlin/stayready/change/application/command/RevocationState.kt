package stayready.change.application.command

import stayready.change.domain.GrantReview

interface RevocationState {
    fun confirmedAssignments(): List<GrantReview>

    fun existing(review: GrantReview): Set<Pair<Long, String>>
}
