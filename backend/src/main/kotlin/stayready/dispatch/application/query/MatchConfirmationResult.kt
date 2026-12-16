package stayready.dispatch.application.query

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Outcome

data class MatchConfirmationResult(
    val attempt: Attempt,
    val outcome: Outcome,
)
