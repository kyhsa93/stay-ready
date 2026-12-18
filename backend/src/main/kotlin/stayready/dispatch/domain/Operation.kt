package stayready.dispatch.domain

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

fun recoveryTarget(
    room: String,
    changeId: String,
) = "restore-" + UUID.nameUUIDFromBytes(("${changeId.length}:$changeId$room").toByteArray())

data class OperationRequest(
    val property: String,
    val reservation: String,
    val kind: String,
    val basis: Long,
    val target: String,
    val json: String,
    val changeId: String?,
    val generation: Long?,
) {
    internal fun allowedBy(arrival: OperationBasis): Boolean {
        val room = arrival.room
        val recovered = kind == "access-grant" && room != null && changeId != null && target == recoveryTarget(room, changeId)
        return arrival.permits(kind, basis, if (recovered) requireNotNull(room) else target, generation)
    }
}

internal data class OperationState(
    val key: String,
    val request: OperationRequest,
    val arrival: OperationBasis,
    val scheduled: Instant,
    val updated: Instant,
    val number: Long = 0,
    val status: String = "scheduled",
    val handedOff: Instant? = null,
    val finished: Instant? = null,
    val reason: String? = null,
    val resultJson: String? = null,
) {
    val active get() = status == "unknown" || status == "in-flight"

    fun due(now: Instant) = RecoveryPolicy.due(status, number, reason, scheduled, updated, now)

    val preparationNumber get() =
        when (status) {
            "scheduled" -> number
            "transient-failure" -> number + 1
            else -> null
        }
}

class Operation private constructor(
    initial: OperationState,
    fresh: Boolean,
) {
    internal var stored = initial.takeUnless { fresh }
        private set

    internal fun saved() {
        stored = state
        transitions.clear()
    }

    internal var state = initial
        private set
    internal val transitions = mutableListOf<Pair<Instant, OperationTransition>>()
    private val permitted get() = state.request.allowedBy(state.arrival)

    companion object {
        fun create(
            request: OperationRequest,
            arrival: OperationBasis,
            now: Instant,
        ): Operation? {
            if (!request.allowedBy(arrival)) return null
            val key = UUID.randomUUID().toString().replace("-", "")
            return Operation(OperationState(key, request, arrival, now, now), true).apply {
                transitions.add(now to OperationTransition.scheduled())
            }
        }

        internal fun restore(state: OperationState) = Operation(state, false)
    }

    fun refresh(
        request: OperationRequest,
        samePayload: Boolean,
        now: Instant,
    ): Boolean {
        val generation = request.generation ?: return false
        val previous = state.request
        require(
            previous.property == request.property && previous.reservation == request.reservation && previous.kind == request.kind &&
                previous.target == request.target && previous.basis == request.basis,
        )
        if (!request.allowedBy(state.arrival)) return false
        val attached = request.kind == "guest-notice" && request.changeId != null && previous.changeId == null && samePayload
        if (attached) {
            state =
                state.copy(request = previous.copy(changeId = request.changeId, generation = previous.generation ?: generation))
        }
        val old = state.request.generation ?: return attached
        val renewed = state.request.copy(generation = generation)
        if (state.active || state.status == "transient-failure") {
            if (old >= generation) return attached
            state = state.copy(request = renewed)
            return true
        }
        if (state.handedOff != null || state.status !in setOf("scheduled", "cancelled")) return attached
        if (old >= generation && !(attached && state.status == "cancelled")) return attached
        val first = state.number == 0L
        state =
            state.copy(
                request = if (first) request else renewed,
                status = "scheduled",
                updated = now,
                scheduled = if (first) now else state.scheduled,
                finished = null,
                reason = null,
            )
        transitions.add(now to OperationTransition.scheduled())
        return true
    }

    fun handoff(
        now: Instant,
        eligible: () -> Boolean,
    ): Boolean {
        if (state.status != "scheduled" || state.scheduled > now) return false
        return send(now, eligible)
    }

    private fun send(
        now: Instant,
        eligible: () -> Boolean,
    ): Boolean {
        val allowed = permitted && eligible()
        val transition = OperationTransition.handoff(allowed)
        state =
            state.copy(
                status = transition.status,
                updated = now,
                reason = null,
                handedOff = state.handedOff ?: now.takeIf { allowed },
                finished = now.takeUnless { allowed },
            )
        transitions.add(now to transition)
        return allowed
    }

    fun record(
        number: Long,
        status: String,
        json: String?,
        reason: String?,
        now: Instant,
    ): Boolean? {
        if (state.number != number || !state.active) return null
        require(status in setOf("in-flight", "unknown", "succeeded", "transient-failure", "permanent-failure"))
        state =
            state.copy(
                status = status,
                updated = now,
                resultJson = json,
                reason = reason,
                finished =
                    now.takeUnless {
                        status == "unknown" || status == "in-flight"
                    },
            )
        transitions.add(now to OperationTransition.outcome(state.request.kind, status, reason, permitted))
        return permitted
    }

    fun retry(now: Instant) = scheduleRetry(now)

    private fun scheduleRetry(now: Instant): Boolean {
        if (state.status != "transient-failure" || !permitted || !state.due(now)) return false
        state =
            state.copy(
                number = state.number + 1,
                status = "scheduled",
                scheduled = now,
                updated = now,
                reason = null,
                handedOff = null,
                finished = null,
            )
        transitions.add(now to OperationTransition.scheduled())
        return true
    }

    fun claim(
        original: Operation,
        now: Instant,
        eligible: () -> Boolean,
    ): Boolean {
        if (state != original.state || !state.due(now)) return false
        val at = now.truncatedTo(ChronoUnit.MICROS)
        if (state.active) {
            state = state.copy(status = "unknown", updated = at, reason = "checking")
            return true
        }
        if (state.status == "transient-failure" && !scheduleRetry(now)) return false
        return send(at, eligible)
    }

    fun resubmit(
        number: Long,
        lookup: Boolean,
        claimedAt: Instant,
        now: Instant,
        eligible: () -> Boolean,
    ): Boolean {
        if (!lookup || state.status != "unknown" || state.reason != "checking" || state.updated != claimedAt ||
            state.number != number
        ) {
            return false
        }
        if (!state.arrival.cancelled && !permitted) return false
        return send(now, eligible)
    }

    fun cancel(now: Instant): Boolean {
        if (state.status != "scheduled") return false
        state = state.copy(status = "cancelled", updated = now, finished = now)
        return true
    }
}
