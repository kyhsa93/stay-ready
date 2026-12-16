package stayready.change.application.query

import stayready.change.domain.GrantReview

interface RevocationQuery {
    fun confirmedAssignments(): List<GrantReview>

    fun existing(review: GrantReview): Set<Pair<Long, String>>
}
