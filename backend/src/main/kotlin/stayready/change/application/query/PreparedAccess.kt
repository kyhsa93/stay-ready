package stayready.change.application.query

import stayready.change.domain.GrantReview

data class PreparedAccess(
    val review: GrantReview,
    val grantId: String,
)
