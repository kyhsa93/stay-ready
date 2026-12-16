package stayready.change.application.command

import stayready.change.domain.GrantReview
import stayready.platform.application.bus.Command
import java.time.Instant

data class FinishChangeNoticeCommand(
    val review: GrantReview,
    val key: String,
    val reason: String?,
    val at: Instant,
) : Command<Unit>
