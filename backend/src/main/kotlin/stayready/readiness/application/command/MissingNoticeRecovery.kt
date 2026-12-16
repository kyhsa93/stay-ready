package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.command.GuestNoticeCommands
import stayready.platform.application.GrantSource
import stayready.platform.application.HousekeepingSource
import stayready.platform.application.NoticeSource
import stayready.readiness.application.query.PmsSource
import stayready.readiness.application.query.ReservationResult
import stayready.readiness.application.query.toGrantObservation
import stayready.readiness.application.query.toNoticeObservation
import stayready.readiness.application.query.toObservation
import stayready.readiness.domain.Assessment
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ReadinessPolicy
import java.time.Clock
import java.time.ZoneId

interface NoticeState {
    fun changing(
        property: String,
        reservation: String,
    ): Boolean

    fun owns(
        command: Command,
        key: String,
    ): Boolean

    fun currentZone(
        command: Command,
        reservationVersion: Long,
    ): ZoneId?
}

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class MissingNoticeRecovery(
    private val operations: OperationLedger,
    private val commands: GuestNoticeCommands,
    private val state: NoticeState,
    private val clock: Clock,
    private val pms: PmsSource,
    private val housekeeping: HousekeepingSource,
    private val grants: GrantSource,
    private val notices: NoticeSource,
) : CheckEffect,
    DispatchGuard {
    private val policy = ReadinessPolicy()

    private fun Assessment.onlyNoticeMissing() =
        conditions.getValue("notice").reasonCode == "notice-missing" &&
            listOf("reservation", "assignment", "housekeeping", "access").all { conditions.getValue(it).status == "met" }

    override fun apply(check: CompletedCheck) {
        if (!check.assessment.onlyNoticeMissing()) return
        val ticket = check.work.ticket
        val booking = check.evidence.reservation?.value ?: return
        val room = booking.assignments.first().roomId
        val version = booking.assignmentVersion ?: return
        val records = check.evidence.notices?.value ?: return
        if (state.changing(ticket.property, ticket.reservation)) return
        val command = commands.create(ticket.property, ticket.reservation, version, room, generation = ticket.generation)
        if (records.isNotEmpty()) {
            val existing = records.singleOrNull() ?: return
            if (existing.roomId != room || existing.assignmentVersion != version || existing.status != "failed" ||
                existing.retryable != true || !state.owns(command, existing.operationKey)
            ) {
                return
            }
        }
        operations.schedule(command, check.at)
    }

    private fun Command.standalone() = kind == "guest-notice" && changeId == null

    override fun eligible(command: Command) = !command.standalone() || !state.changing(command.property, command.reservation)

    override fun prepare(attempt: Attempt): Boolean {
        val command = attempt.command
        if (!command.standalone()) return true
        val property = command.property
        val reservation = command.reservation
        val version = command.basis
        val booking = (pms.reservation(property, reservation) as? ReservationResult.Found)?.observation ?: return false
        val room =
            booking.value.assignments
                .firstOrNull()
                ?.roomId
        if (booking.value.assignmentVersion != version || room != command.target) return false
        val zone = state.currentZone(command, booking.value.reservationVersion) ?: return false
        val evidence =
            ReadinessEvidence(
                booking,
                housekeeping.condition(property, command.target)?.toObservation(),
                grants.grants(property, reservation).toGrantObservation(),
                notices.notices(property, reservation, version).toNoticeObservation(),
            )
        if (!policy.assess(evidence, clock.instant(), zone).onlyNoticeMissing()) return false
        val entries = evidence.notices?.value ?: return false
        if (attempt.number == 0L) return entries.isEmpty()
        val previous = entries.singleOrNull() ?: return false
        return previous.operationKey == attempt.key && previous.roomId == command.target && previous.assignmentVersion == version &&
            previous.status == "failed" && previous.retryable == true
    }
}
