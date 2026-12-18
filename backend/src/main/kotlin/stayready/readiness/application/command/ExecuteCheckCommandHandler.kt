package stayready.readiness.application.command

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.application.CheckTasks
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.application.event.CheckCompletedEvent
import stayready.readiness.application.support.ResponsePolicy
import stayready.readiness.domain.CheckFindings
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ReadinessPolicy
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.cqrs.application.EventBus
import stayready.shared.http.application.CallDeadline
import stayready.shared.integration.application.GrantSource
import stayready.shared.integration.application.HousekeepingSource
import stayready.shared.integration.application.NoticeSource
import stayready.shared.transaction.application.Transactions
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ExecuteCheckCommandHandler(
    private val tasks: CheckTasks,
    private val queue: CheckQueue,
    private val commandBus: CommandBus,
    private val tx: Transactions,
    private val arrivalLock: ArrivalLock,
    private val clock: Clock,
    private val pms: PmsAdapter,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
    private val eventBus: EventBus,
    private val controls: List<CheckControl> = emptyList(),
    private val revocations: GrantRevocationState? = null,
) : CommandHandler<ExecuteCheckCommand, Boolean> {
    private val log = LoggerFactory.getLogger(javaClass)
    private val policy = ReadinessPolicy()
    private val running = ConcurrentHashMap.newKeySet<String>()

    private fun runNext(): Boolean {
        val seen = mutableSetOf<String>()
        repeat(100) {
            val id = queue.pending() ?: return false
            if (!seen.add(id)) return false
            if (run(id)) return true
        }
        return false
    }

    override fun execute(command: ExecuteCheckCommand): Boolean = command.id?.let(::run) ?: runNext()

    private fun run(id: String): Boolean {
        if (!running.add(id)) return false
        try {
            val work = queue.load(id) ?: return false
            if (!work.current) {
                return fail(work, "superseded")
            }
            val evidence =
                try {
                    collect(work)
                } catch (_: RuntimeException) {
                    return fail(work, "check-execution-failed")
                }
            val error = controls.firstNotNullOfOrNull { it.beforeCommit(work) }
            return if (error != null) {
                fail(work, error)
            } else {
                finish(id) {
                    val zone = queue.lockPropertyZone(work.ticket.property)
                    complete(work.copy(zone = zone), evidence)
                }
            }
        } finally {
            running.remove(id)
        }
    }

    private fun finish(
        id: String,
        block: () -> Unit,
    ): Boolean {
        repeat(3) {
            try {
                tx.write(block)
                return true
            } catch (error: RuntimeException) {
                if (!tx.rolledBackByDeadlock(error)) throw error
            }
        }
        log.warn("검사 완료 교착 재시도 한도 도달 checkId={}", id)
        return false
    }

    private fun fail(
        work: CheckWork,
        reason: String,
    ) = finish(work.ticket.id) {
        queue.lockPropertyZone(work.ticket.property)
        commandBus.execute(FinishCheckCommand(work.ticket, clock.instant(), ExecuteCheckResult.Failed(reason)))
    }

    private fun collect(work: CheckWork): ReadinessEvidence {
        val ticket = work.ticket
        val property = ticket.property
        val id = ticket.reservation
        val deadline = CallDeadline(Duration.ofSeconds(1))
        val source = (deadline.within { pms.reservation(property, id) } as? GetReservationResult.Found)?.observation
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
        val reads = mutableListOf<FutureTask<*>>()

        fun <T> submit(read: () -> T): FutureTask<T?> {
            val task = FutureTask<T?> { if (deadline.remaining() == 0L) null else deadline.within(read) }
            reads.add(task)
            tasks.execute(task)
            return task
        }

        fun <T> FutureTask<T>.result(): T? =
            try {
                get(deadline.remaining(), TimeUnit.NANOSECONDS)
            } catch (_: TimeoutException) {
                null
            } catch (failure: ExecutionException) {
                throw IllegalStateException(failure.cause)
            }

        try {
            val access = submit { grants.grants(property, id).toGrantObservation() }
            val condition = submit { housekeeping.condition(property, room)?.toObservation() }
            val notice = submit { notices.notices(property, id, version).toNoticeObservation() }
            return ReadinessEvidence(source, condition.result(), access.result(), notice.result())
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException(failure)
        } finally {
            reads.forEach { it.cancel(true) }
        }
    }

    private fun complete(
        work: CheckWork,
        raw: ReadinessEvidence,
    ) {
        val ticket = work.ticket
        arrivalLock.withArrivalLock(ticket.property, ticket.reservation) {
            val evidence = raw.copy(lastConfirmed = queue.lastConfirmed(ticket))
            val blocked = queue.blockedReason(ticket)
            val now = clock.instant()
            val expectedNotice = work.noticeId.takeIf { evidence.reservation?.value?.assignmentVersion == ticket.assignmentVersion }
            val revoking =
                evidence.grants?.value.orEmpty().any {
                    it.status == "active" && it.assignmentVersion == ticket.assignmentVersion &&
                        revocations?.revoking(ticket, it.grantId) == true
                }
            val assessment = policy.assess(evidence, now, work.zone, expectedNotice, revoking)
            val checkIn =
                evidence.reservation?.value?.checkInAt?.takeUnless {
                    assessment.conditions.getValue("reservation").status == "unknown"
                } ?: work.checkInAt
            val advice =
                ResponsePolicy.recommend(
                    assessment.toResponseAssessment(),
                    checkIn,
                    now,
                    blocked.takeUnless { expectedNotice != null && assessment.readiness == "ready" && it != "assignment-superseded" },
                    assigneeMissing =
                        evidence.housekeeping
                            ?.value
                            ?.assigneeId
                            .isNullOrBlank(),
                )
            val completed = CheckCompletedEvent(work, now, evidence, assessment, advice)
            val reason = advice.reasonCodes.joinToString(",").ifBlank { assessment.conditions.getValue("reservation").reasonCode }
            val findings = CheckFindings(work.noticeId, work.zone, evidence, assessment)
            val result = ExecuteCheckResult.Verdict(assessment.readiness, advice.priority, reason)
            if (commandBus.execute(FinishCheckCommand(ticket, now, result, findings))) {
                if (completed.cancelled || assessment.readiness != "excluded") eventBus.publish(completed)
            }
        }
    }
}
