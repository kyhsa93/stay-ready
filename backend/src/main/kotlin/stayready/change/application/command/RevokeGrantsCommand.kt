package stayready.change.application.command

import stayready.change.domain.GrantEvidence
import stayready.change.domain.GrantReview

data class RevokeGrantsCommand(
    val review: GrantReview,
    val evidence: GrantEvidence?,
)
