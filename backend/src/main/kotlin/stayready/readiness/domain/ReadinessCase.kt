package stayready.readiness.domain

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.HexFormat
import java.util.UUID

data class CheckRequest(
    val trigger: String,
    val key: String?,
    val noticeId: String?,
    val assignment: Long?,
    val batch: String?,
) {
    init {
        require(trigger in setOf("manual", "scheduled", "event", "final"))
        require((trigger == "manual") == (key != null))
        require(batch == null || trigger == "scheduled")
    }

    internal fun scheduledId(
        property: String,
        reservation: String,
    ): String? {
        val id = batch ?: return null
        val source = "${property.length}:$property${reservation.length}:$reservation$id"
        return "scheduled-" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.toByteArray()))
    }
}

data class CheckWindow(
    val date: LocalDate,
    val zone: ZoneId,
    val readiness: String,
)

data class CheckIdentity(
    val id: String,
    val generation: Long,
    val version: Long,
    val assignment: Long?,
)

data class CheckDecision(
    val verdict: String?,
    val priority: String?,
    val reason: String?,
    val findings: CheckFindings? = null,
)

internal data class PendingCheck(
    val identity: CheckIdentity,
    val request: CheckRequest,
    val at: Instant,
    val status: String = "pending",
)

internal data class FinishedCheck(
    val id: String,
    val at: Instant,
    val conclusion: CheckBasis.Conclusion,
    val status: String,
    val scheduled: Boolean,
    val verdict: String? = null,
    val error: String? = null,
    val replacement: String? = null,
    val priority: String? = null,
    val findings: CheckFindings? = null,
)

internal data class Exclusion(
    val version: Long,
    val status: String = "cancelled",
    val readiness: String = "excluded",
    val priority: String = "normal",
)

class ReadinessCase private constructor(
    val property: String,
    val reservation: String,
    private val basis: CheckBasis,
    private val confirmed: Boolean,
    private val problems: List<OpenProblem>,
) {
    internal var pending: PendingCheck? = null
        private set
    internal var finished: FinishedCheck? = null
        private set
    internal var exclusion: Exclusion? = null
        private set
    internal val changes = ProblemChanges(problems)

    companion object {
        internal fun restore(
            property: String,
            reservation: String,
            basis: CheckBasis,
            confirmed: Boolean,
            problems: List<OpenProblem>,
        ) = ReadinessCase(property, reservation, basis, confirmed, problems)
    }

    fun start(
        request: CheckRequest,
        at: Instant,
        previous: String?,
        window: CheckWindow?,
    ): String? {
        if (previous != null) return previous
        if (basis.cancelled) return null
        if (request.trigger == "manual" &&
            (window == null || window.readiness == "excluded" || at.atZone(window.zone).toLocalDate() != window.date)
        ) {
            return null
        }
        if (request.trigger == "final" && !basis.acceptsFinal(request.noticeId, request.assignment)) return null
        return enqueue(request, at)
    }

    private fun enqueue(
        request: CheckRequest,
        at: Instant,
    ): String {
        val id = request.scheduledId(property, reservation) ?: UUID.randomUUID().toString().replace("-", "")
        pending = PendingCheck(CheckIdentity(id, basis.generation + 1, basis.version, basis.assignment), request, at)
        return id
    }

    fun finish(
        ticket: CheckIdentity,
        status: CheckStatus?,
        nextId: String?,
        at: Instant,
        decision: CheckDecision,
    ): Boolean {
        if (status?.status != "pending") return false
        val current = basis.matches(ticket.generation, ticket.version, ticket.assignment)
        val conclusion = basis.conclude(current, decision.verdict, decision.reason)
        finished =
            when {
                basis.cancelled -> {
                    FinishedCheck(ticket.id, at, conclusion, "completed", scheduled = status.scheduled, verdict = "excluded")
                }

                !current -> {
                    val replacement =
                        if (ticket.generation == basis.generation) {
                            enqueue(CheckRequest("event", null, null, null, null), at)
                        } else {
                            requireNotNull(nextId)
                        }
                    FinishedCheck(ticket.id, at, conclusion, "superseded", status.scheduled, replacement = replacement)
                }

                decision.verdict == null -> {
                    FinishedCheck(ticket.id, at, conclusion, "failed", status.scheduled, error = requireNotNull(decision.reason))
                }

                else -> {
                    require(
                        decision.verdict in setOf("ready", "not-ready", "excluded") &&
                            decision.priority in setOf("normal", "watch", "urgent"),
                    )
                    FinishedCheck(
                        ticket.id,
                        at,
                        conclusion,
                        "completed",
                        scheduled = status.scheduled,
                        verdict = decision.verdict,
                        priority = decision.priority,
                        findings = decision.findings,
                    )
                }
            }
        return finished?.priority != null
    }

    fun cancel(version: Long): Boolean {
        if (!confirmed || version < basis.version) return false
        exclusion = Exclusion(version)
        return true
    }

    fun closeProblems(at: Instant) {
        check(basis.cancelled)
        changes.close(at) { true }
    }

    fun reviseAssignment(
        generation: Long,
        assessment: Assessment,
        evidence: ReadinessEvidence,
        at: Instant,
    ): OpenProblem? {
        if (basis.cancelled || basis.generation != generation) return null
        val assignment = assessment.conditions.getValue("assignment")
        if (assignment.status == "met") {
            changes.close(at) {
                it.reason in setOf("unassigned", "partial-assignment", "overlapping-assignment", "out-of-service", "fault")
            }
            return null
        }
        if (assignment.status != "unmet") return null
        val booking = evidence.reservation?.value ?: return null
        val room = booking.assignments.firstOrNull()?.roomId
        return changes.open(room ?: reservation, assignment.reasonCode ?: return null, at)
    }

    fun reviseHousekeeping(
        generation: Long,
        assessment: Assessment,
        evidence: ReadinessEvidence,
        at: Instant,
    ): OpenProblem? {
        if (basis.cancelled || basis.generation != generation) return null
        val assignment = assessment.conditions.getValue("assignment")
        if (assignment.status == "unknown") return null
        val housekeeping = assessment.conditions.getValue("housekeeping")
        if (assignment.status != "met" || housekeeping.status == "met") {
            changes.close(at) { it.reason == "housekeeping-delay" }
            return null
        }
        if (housekeeping.status != "unmet" || evidence.housekeeping == null) return null
        val version =
            evidence.reservation
                ?.value
                ?.assignmentVersion
                ?.toString() ?: return null
        changes.close(at) { it.reason == "housekeeping-delay" && it.target != version }
        return changes.open(version, "housekeeping-delay", at)
    }
}
