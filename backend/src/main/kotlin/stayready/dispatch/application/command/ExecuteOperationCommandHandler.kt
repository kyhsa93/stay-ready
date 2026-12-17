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
import stayready.dispatch.application.OperationRecovery
import stayready.dispatch.application.Outcome
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.http.application.Snapshot
import stayready.shared.integration.application.NoticeSource
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ExecuteOperationCommandHandler(
    private val queue: OperationRecovery,
    private val gateway: CommandGateway,
    private val commandBus: CommandBus,
    private val notices: NoticeSource,
    private val clock: Clock,
    private val mapper: JsonMapper,
    private val guards: List<DispatchGuard> = emptyList(),
    private val controls: List<DispatchControl> = emptyList(),
    private val active: ActiveOperationLock? = null,
) : CommandHandler<ExecuteOperationCommand, Boolean> {
    private val running = ConcurrentHashMap.newKeySet<String>()

    private fun runNext(): Boolean = queue.candidates().any(::run)

    override fun execute(command: ExecuteOperationCommand): Boolean = command.key?.let { run(it, command.probe) } ?: runNext()

    private fun run(
        key: String,
        probe: Boolean = false,
    ): Boolean {
        if (!running.add(key)) return false
        try {
            if (probe) return probeActive(key)
            controls.forEach { it.beforeHandoff(key) }
            val work = queue.claim(key, ::prepare, clock::instant, ::eligible) ?: return false
            if (work.lookup) recover(work) else submit(work.attempt)
            return true
        } finally {
            running.remove(key)
        }
    }

    private fun probeActive(key: String): Boolean {
        val attempt = active?.active(key) ?: return false
        val reply = gateway.lookup(attempt) as? CommandReply.Confirmed ?: return false
        if (reply.lastAttemptNo != attempt.number) return false
        val outcome =
            if (attempt.command.kind == "guest-notice") {
                noticeEvidence(attempt, reply, false, false) ?: return false
            } else {
                interpret(attempt, reply, "lookup-unavailable")
            }
        return outcome.status != "unknown" && commandBus.execute(RecordOperationCommand(attempt, outcome))
    }

    private fun prepare(attempt: Attempt) = guards.all { it.prepare(attempt) }

    private fun eligible(command: Command) = guards.all { it.eligible(command) }

    private fun submit(attempt: Attempt) {
        controls.forEach { it.afterHandoff(attempt) }
        val reply = gateway.submit(attempt)
        if (Thread.currentThread().isInterrupted) return
        val outcome =
            when (reply) {
                CommandReply.Conflict -> {
                    if (attempt.number == 0L) {
                        Outcome("permanent-failure", reason = "operation-conflict")
                    } else {
                        unknown("response-lost")
                    }
                }

                is CommandReply.NotSent -> {
                    unknown(reply.reason)
                }

                is CommandReply.Rejected -> {
                    Outcome("permanent-failure", reason = "http-${reply.httpStatus}")
                }

                else -> {
                    interpret(attempt, reply, "response-lost")
                }
            }
        commandBus.execute(RecordOperationCommand(attempt, outcome))
    }

    private fun recover(work: DispatchWork) {
        val attempt = work.attempt
        val reply = gateway.lookup(attempt)
        if (Thread.currentThread().isInterrupted) return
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
            commandBus.execute(RecordOperationCommand(attempt, outcome))
        } else if (resend && !prepare(attempt)) {
            commandBus.execute(RecordOperationCommand(attempt, unknown("eligibility-unconfirmed")))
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
