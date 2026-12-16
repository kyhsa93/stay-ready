package stayready.dispatch.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.CommandGateway
import stayready.dispatch.application.CommandReply
import stayready.dispatch.application.CommandResult
import stayready.dispatch.application.DispatchControl
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.DispatchWork
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.OperationRecovery
import stayready.dispatch.application.Outcome
import stayready.platform.application.NoticeSource
import stayready.platform.application.Snapshot
import stayready.platform.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationResults(
    private val ledger: OperationLedger,
    private val tx: Transactions,
    private val clock: Clock,
    private val effects: List<OperationEffect> = emptyList(),
) {
    fun accept(
        attempt: Attempt,
        outcome: Outcome,
    ): Boolean =
        tx.write {
            val active = ledger.active(attempt.key) ?: return@write false
            if (active.number != attempt.number) return@write false
            val at = clock.instant()
            if (!ledger.record(attempt.key, attempt.number, outcome, at)) {
                effects.forEach { it.reconcile(active, outcome, at) }
                return@write false
            }
            effects.forEach { it.apply(active, outcome, at) }
            true
        }
}

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationExecutor(
    private val queue: OperationRecovery,
    private val gateway: CommandGateway,
    private val results: OperationResults,
    private val notices: NoticeSource,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val guards: List<DispatchGuard> = emptyList(),
    private val controls: List<DispatchControl> = emptyList(),
) {
    private val running = ConcurrentHashMap.newKeySet<String>()

    fun runNext(): Boolean = queue.candidates().any(::run)

    fun run(key: String): Boolean {
        if (!running.add(key)) return false
        try {
            controls.forEach { it.beforeHandoff(key) }
            val work = queue.claim(key, ::prepare, clock::instant, ::eligible) ?: return false
            if (work.lookup) recover(work) else submit(work.attempt)
            return true
        } finally {
            running.remove(key)
        }
    }

    private fun prepare(attempt: Attempt) = guards.all { it.prepare(attempt) }

    private fun eligible(command: Command) = guards.all { it.eligible(command) }

    private fun submit(attempt: Attempt) {
        controls.forEach { it.afterHandoff(attempt) }
        val reply = gateway.submit(attempt)
        val outcome =
            when (reply) {
                CommandReply.Conflict -> {
                    if (attempt.number == 0L) {
                        Outcome("permanent-failure", reason = "operation-conflict")
                    } else {
                        unknown("response-lost")
                    }
                }

                is CommandReply.Rejected -> {
                    Outcome("permanent-failure", reason = "http-${reply.httpStatus}")
                }

                else -> {
                    interpret(attempt, reply, "response-lost")
                }
            }
        results.accept(attempt, outcome)
    }

    private fun recover(work: DispatchWork) {
        val attempt = work.attempt
        val reply = gateway.lookup(attempt)
        val previousFailure =
            reply is CommandReply.Confirmed && reply.lastAttemptNo == attempt.number - 1 &&
                reply.result is CommandResult.Failed && reply.result.retryable
        val missing = reply == CommandReply.NotReceived && attempt.number == 0L
        val resend = previousFailure || missing
        val outcome =
            when {
                attempt.command.kind == "guest-notice" -> noticeEvidence(attempt, reply, previousFailure, missing)
                resend -> null
                else -> interpret(attempt, reply, "lookup-unavailable")
            }
        if (outcome != null) {
            results.accept(attempt, outcome)
        } else if (resend && !prepare(attempt)) {
            results.accept(attempt, unknown("eligibility-unconfirmed"))
        } else if (resend) {
            queue.resubmit(work, clock.instant(), ::eligible)?.let(::submit)
        }
    }

    private fun noticeEvidence(
        attempt: Attempt,
        reply: CommandReply,
        previousFailure: Boolean,
        missing: Boolean,
    ): Outcome? {
        val command = attempt.command
        val conflict = unknown("notice-conflict")
        val snapshot = notices.notices(command.property, command.reservation, command.basis)
        if (snapshot !is Snapshot.Complete) return unknown("notice-unavailable")
        if (snapshot.items.isEmpty() && missing) return null
        val record = snapshot.items.singleOrNull() ?: return conflict
        if (record.operationKey != attempt.key || record.roomId != command.target ||
            record.assignmentVersion != command.basis || reply !is CommandReply.Confirmed
        ) {
            return conflict
        }
        if (previousFailure && record.status == "failed" && record.retryable == true) return null
        val consistent =
            when (val result = reply.result) {
                CommandResult.Pending -> {
                    record.status == "pending"
                }

                is CommandResult.Failed -> {
                    record.status == "failed" && record.retryable == result.retryable
                }

                is CommandResult.Succeeded -> {
                    record.status == "succeeded" && record.noticeId != null &&
                        mapper.readTree(result.resultJson).path("noticeId").asString() == record.noticeId
                }
            }
        return if (consistent) interpret(attempt, reply, "notice-conflict") else conflict
    }

    private fun interpret(
        attempt: Attempt,
        reply: CommandReply,
        reason: String,
    ): Outcome {
        if (reply !is CommandReply.Confirmed || reply.lastAttemptNo != attempt.number) return unknown(reason)
        return when (val result = reply.result) {
            CommandResult.Pending -> {
                Outcome("in-flight", reason = "pending")
            }

            is CommandResult.Succeeded -> {
                Outcome("succeeded", result.resultJson)
            }

            is CommandResult.Failed -> {
                Outcome(
                    if (result.retryable) "transient-failure" else "permanent-failure",
                    reason = result.reasonCode,
                )
            }
        }
    }

    private fun unknown(reason: String) = Outcome("unknown", reason = reason)
}
