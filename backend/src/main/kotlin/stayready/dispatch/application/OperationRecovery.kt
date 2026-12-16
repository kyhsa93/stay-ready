package stayready.dispatch.application

import stayready.dispatch.application.event.OperationRecordedEvent
import java.time.Instant

data class DispatchWork(
    val attempt: Attempt,
    val lookup: Boolean,
    val claimedAt: Instant,
)

interface OperationRecovery {
    fun candidates(): List<String>

    fun claim(
        key: String,
        prepare: (Attempt) -> Boolean,
        currentTime: () -> Instant,
        eligible: (Command) -> Boolean,
    ): DispatchWork?

    fun resubmit(
        work: DispatchWork,
        now: Instant,
        eligible: (Command) -> Boolean,
    ): Attempt?
}

fun interface DispatchGuard {
    fun prepare(attempt: Attempt): Boolean = true

    fun eligible(command: Command): Boolean
}

fun interface OperationEffect {
    fun handle(event: OperationRecordedEvent)
}

interface DispatchControl {
    fun beforeHandoff(key: String) {}

    fun afterHandoff(attempt: Attempt) {}
}
