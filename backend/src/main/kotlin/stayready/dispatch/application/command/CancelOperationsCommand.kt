package stayready.dispatch.application.command

import stayready.shared.cqrs.application.Command
import java.time.Instant

data class CancelOperationsCommand(
    val property: String,
    val reservation: String,
    val now: Instant,
) : Command<Int>
