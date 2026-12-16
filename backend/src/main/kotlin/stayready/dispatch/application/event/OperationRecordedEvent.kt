package stayready.dispatch.application.event

import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Outcome
import stayready.platform.application.bus.Event
import java.time.Instant

data class OperationRecordedEvent(
    val attempt: Attempt,
    val outcome: Outcome,
    val at: Instant,
    val accepted: Boolean,
) : Event
