package stayready.change.application.command

import stayready.change.domain.GrantReview

data class PreparedAccess(
    val review: GrantReview,
    val grantId: String,
)
