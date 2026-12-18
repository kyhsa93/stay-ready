package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.CancelRoomChangesCommand
import stayready.change.application.command.RecoveryState
import stayready.change.application.command.VerifyAssignmentCommand
import stayready.dispatch.application.Command
import stayready.dispatch.application.command.ScheduleOperationCommand
import stayready.dispatch.application.recoveryReference
import stayready.readiness.application.event.CheckCompletedEvent
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventHandler
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentReviewEventHandler(
    private val commandBus: CommandBus,
    private val recovery: RecoveryState,
    private val mapper: JsonMapper,
) : EventHandler<CheckCompletedEvent> {
    override fun handle(event: CheckCompletedEvent) {
        if (event.cancelled) return
        val ticket = event.work.ticket
        commandBus.execute(VerifyAssignmentCommand(ticket.property, ticket.reservation, event.at))
        if (!event.assigned) return
        val current = recovery.current(ticket.property, ticket.reservation, event.at) ?: return
        val basis = current.review
        if (basis.generation != ticket.generation || basis.version != ticket.assignmentVersion ||
            current.reservationVersion != ticket.reservationVersion
        ) {
            return
        }
        if (!current.recovered) {
            commandBus.execute(CancelRoomChangesCommand(ticket.property, ticket.reservation, event.at, current))
        }
        val plan = if (current.recovered) current else recovery.current(ticket.property, ticket.reservation, event.at) ?: return
        val review = plan.review
        if (!plan.recovered || review.generation != ticket.generation || review.version != basis.version) return

        fun schedule(
            kind: String,
            target: String,
            payload: Map<String, Any>,
        ) {
            val command =
                Command(
                    ticket.property,
                    ticket.reservation,
                    kind,
                    review.version,
                    target,
                    mapper.writeValueAsString(payload),
                    review.changeId,
                    ticket.generation,
                )
            commandBus.execute(ScheduleOperationCommand(command, event.at))
        }
        for ((grant, status) in plan.revocations) {
            if (status in setOf("scheduled", "cancelled", "transient-failure", "unknown", "in-flight")) {
                schedule(
                    "access-revocation",
                    grant,
                    mapOf(
                        "reservationId" to ticket.reservation,
                        "roomId" to review.room,
                        "assignmentVersion" to review.version,
                        "grantId" to grant,
                    ),
                )
            }
        }
        if (plan.cleared && event.missingAccess && event.revoked.containsAll(plan.revocations.keys)) {
            schedule("access-grant", recoveryReference(review.room, review.changeId), plan.payload())
        }
    }
}
