package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.GrantSource
import stayready.platform.application.HousekeepingSource
import stayready.platform.application.NoticeSource
import stayready.platform.application.Transactions
import stayready.readiness.application.query.PmsSource
import stayready.readiness.application.query.ReservationResult
import stayready.readiness.application.query.toGrantObservation
import stayready.readiness.application.query.toNoticeObservation
import stayready.readiness.application.query.toObservation
import stayready.readiness.domain.Assessment
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ReadinessPolicy
import stayready.readiness.domain.ResponseAdvice
import stayready.readiness.domain.ResponsePolicy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

data class CheckWork(
    val ticket: CheckTicket,
    val trigger: String,
    val noticeId: String?,
    val zone: ZoneId,
    val checkInAt: Instant,
    val current: Boolean,
)

data class CompletedCheck(
    val work: CheckWork,
    val at: Instant,
    val evidence: ReadinessEvidence,
    val assessment: Assessment,
    val advice: ResponseAdvice,
)

interface CheckQueue {
    fun pending(): List<String>

    fun load(id: String): CheckWork?

    fun lastConfirmed(ticket: CheckTicket): Map<String, Instant>

    fun blockedReason(ticket: CheckTicket): String?

    fun save(check: CompletedCheck)
}

fun interface CheckEffect {
    fun apply(check: CompletedCheck)
}

fun interface CancellationEffect {
    fun cancel(check: CompletedCheck)
}

fun interface CheckControl {
    fun beforeCommit(work: CheckWork): String?
}

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CheckExecutor(
    private val queue: CheckQueue,
    private val store: CheckStore,
    private val tx: Transactions,
    private val clock: Clock,
    private val pms: PmsSource,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
    private val effects: List<CheckEffect> = emptyList(),
    private val controls: List<CheckControl> = emptyList(),
    private val cancellations: List<CancellationEffect> = emptyList(),
) {
    private val policy = ReadinessPolicy()
    private val running = ConcurrentHashMap.newKeySet<String>()

    fun runNext(): Boolean = queue.pending().any(::run)

    fun run(id: String): Boolean {
        if (!running.add(id)) return false
        try {
            val work = queue.load(id) ?: return false
            if (!work.current) {
                fail(work, "superseded")
                return true
            }
            val evidence =
                try {
                    collect(work)
                } catch (_: RuntimeException) {
                    fail(work, "check-execution-failed")
                    return true
                }
            val error = controls.firstNotNullOfOrNull { it.beforeCommit(work) }
            if (error != null) fail(work, error) else complete(work, evidence)
            return true
        } finally {
            running.remove(id)
        }
    }

    private fun fail(
        work: CheckWork,
        reason: String,
    ) {
        store.finish(work.ticket, clock.instant(), CheckResult.Failed(reason)) {}
    }

    private fun collect(work: CheckWork): ReadinessEvidence {
        val ticket = work.ticket
        val property = ticket.property
        val id = ticket.reservation
        val source = (pms.reservation(property, id) as? ReservationResult.Found)?.observation
        val booking = source?.value
        val version = booking?.assignmentVersion
        if (booking == null || booking.reservationVersion < ticket.reservationVersion ||
            (booking.status != "cancelled" && ticket.assignmentVersion != null && version != null && version < ticket.assignmentVersion)
        ) {
            return ReadinessEvidence(null, null, null, null)
        }
        val onlyBooking = ReadinessEvidence(source, null, null, null)
        val initial = policy.assess(onlyBooking, clock.instant(), work.zone)
        if (initial.conditions.getValue("reservation").status != "met" ||
            initial.conditions.getValue("assignment").status == "unmet" || version == null
        ) {
            return onlyBooking
        }
        val room = booking.assignments.first().roomId
        return ReadinessEvidence(
            source,
            housekeeping.condition(property, room)?.toObservation(),
            grants.grants(property, id).toGrantObservation(),
            notices.notices(property, id, version).toNoticeObservation(),
        )
    }

    private fun complete(
        work: CheckWork,
        raw: ReadinessEvidence,
    ) {
        val ticket = work.ticket
        tx.withArrivalLock(ticket.property, ticket.reservation) {
            val evidence = raw.copy(lastConfirmed = queue.lastConfirmed(ticket))
            val blocked = queue.blockedReason(ticket)
            val now = clock.instant()
            val assessment = policy.assess(evidence, now, work.zone)
            val checkIn =
                evidence.reservation?.value?.checkInAt?.takeUnless {
                    assessment.conditions.getValue("reservation").status == "unknown"
                } ?: work.checkInAt
            val advice = ResponsePolicy.recommend(assessment, checkIn, now, blocked)
            val completed = CompletedCheck(work, now, evidence, assessment, advice)
            val reason = advice.reasonCodes.joinToString(",").ifBlank { assessment.conditions.getValue("reservation").reasonCode }
            store.finish(ticket, now, CheckResult.Verdict(assessment.readiness, advice.priority, reason)) {
                queue.save(completed)
                when {
                    assessment.conditions.getValue("reservation").reasonCode == "cancelled" -> {
                        cancellations.forEach {
                            it.cancel(completed)
                        }
                    }

                    assessment.readiness != "excluded" -> {
                        effects.forEach { it.apply(completed) }
                    }
                }
            }
        }
    }
}
