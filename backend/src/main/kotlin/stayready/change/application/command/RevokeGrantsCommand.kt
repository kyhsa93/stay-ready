package stayready.change.application.command

import stayready.change.domain.GrantEvidence
import stayready.change.domain.GrantReview
import stayready.shared.cqrs.application.Command

data class RevokeGrantsCommand(
    val review: GrantReview,
    val evidence: GrantEvidence?,
) : Command<RevokeGrantsResult>
