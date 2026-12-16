package stayready.dispatch.application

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
        now: Instant,
        eligible: (Command) -> Boolean,
    ): DispatchWork?

    fun resubmit(
        work: DispatchWork,
        now: Instant,
        eligible: (Command) -> Boolean,
    ): Attempt?
}

fun interface DispatchGuard {
    fun eligible(command: Command): Boolean
}

fun interface OperationEffect {
    fun apply(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    )
}

interface DispatchControl {
    fun beforeHandoff(key: String) {}

    fun afterHandoff(attempt: Attempt) {}
}
