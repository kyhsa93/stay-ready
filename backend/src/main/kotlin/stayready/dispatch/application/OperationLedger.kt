package stayready.dispatch.application

import stayready.dispatch.application.command.ActiveOperationLock
import stayready.dispatch.domain.recoveryTarget
import java.time.Instant

data class Command(
    val property: String,
    val reservation: String,
    val kind: String,
    val basis: Long,
    val target: String,
    val json: String,
    val changeId: String? = null,
    val generation: Long? = null,
)

fun Command.restores(room: String) = kind == "access-grant" && changeId != null && target == recoveryTarget(room, changeId)

fun recoveryReference(
    room: String,
    changeId: String,
) = recoveryTarget(room, changeId)

data class Attempt(
    val key: String,
    val number: Long,
    val command: Command,
)

data class Outcome(
    val status: String,
    val resultJson: String? = null,
    val reason: String? = null,
)

interface OperationLedger : ActiveOperationLock {
    fun schedule(
        command: Command,
        now: Instant,
    ): String?

    fun handoff(
        key: String,
        now: Instant,
        eligible: (Command) -> Boolean,
    ): Attempt?

    fun record(
        key: String,
        number: Long,
        outcome: Outcome,
        now: Instant,
    ): Boolean

    fun cancelScheduled(
        property: String,
        reservation: String,
        now: Instant,
    ): Int

    fun retry(
        key: String,
        now: Instant,
    ): Boolean
}
