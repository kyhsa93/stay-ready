package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.support.GuestNoticeFactory
import stayready.platform.application.bus.EventHandler
import stayready.readiness.application.command.NoticeState
import stayready.readiness.application.support.onlyNoticeMissing

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RecoverMissingNoticeEventHandler(
    private val operations: OperationLedger,
    private val commands: GuestNoticeFactory,
    private val state: NoticeState,
) : EventHandler<CheckCompletedEvent> {
    override fun handle(event: CheckCompletedEvent) {
        if (event.cancelled) return
        if (!event.assessment.onlyNoticeMissing()) return
        val ticket = event.work.ticket
        val booking = event.evidence.reservation?.value ?: return
        val room = booking.assignments.first().roomId
        val version = booking.assignmentVersion ?: return
        val records = event.evidence.notices?.value ?: return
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
        operations.schedule(command, event.at)
    }
}
