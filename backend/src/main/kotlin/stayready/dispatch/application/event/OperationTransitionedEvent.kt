package stayready.dispatch.application.event

import stayready.dispatch.application.Command
import stayready.shared.cqrs.application.Event
import java.time.Instant

data class OperationTransitionedEvent(
    val key: String,
    val command: Command,
    val at: Instant,
    val status: String,
    val reason: String?,
    val blockedStep: String?,
) : Event
