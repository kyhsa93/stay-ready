package stayready.change.application.command

import stayready.shared.cqrs.application.Command
import java.time.Instant

data class CancelRoomChangesCommand(
    val property: String,
    val reservation: String,
    val at: Instant,
    val repaired: RecoveryPlan? = null,
) : Command<Unit>
