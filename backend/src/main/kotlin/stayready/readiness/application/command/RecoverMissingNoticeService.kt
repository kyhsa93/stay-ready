package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.command.BuildGuestNoticeService
import stayready.readiness.domain.Assessment

internal fun Assessment.onlyNoticeMissing() =
    conditions.getValue("notice").reasonCode == "notice-missing" &&
        listOf("reservation", "assignment", "housekeeping", "access").all { conditions.getValue(it).status == "met" }

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecoverMissingNoticeService(
    private val operations: OperationLedger,
    private val commands: BuildGuestNoticeService,
    private val state: NoticeState,
    private val verifier: VerifyGuestNoticeService,
) : CheckEffect,
    DispatchGuard {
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
        return verifier.ready(command, null, attempt.key, attempt.number > 0)
    }
}
