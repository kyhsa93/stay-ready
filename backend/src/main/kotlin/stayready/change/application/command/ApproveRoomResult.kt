package stayready.change.application.command

import stayready.change.domain.Refusal
import java.time.Instant

sealed interface ApproveRoomResult {
    data class Accepted(
        val room: String,
        val at: Instant,
        val created: Boolean,
    ) : ApproveRoomResult

    data class Rejected(
        val reason: Refusal,
    ) : ApproveRoomResult
}
