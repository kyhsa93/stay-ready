package stayready.change.application.command

import stayready.change.domain.GrantEvidence
import stayready.change.domain.GrantReview
import stayready.platform.application.bus.Command

data class RevokeGrantsCommand(
    val review: GrantReview,
    val evidence: GrantEvidence?,
) : Command<RevokeGrantsResult>
