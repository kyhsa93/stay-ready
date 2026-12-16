package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler
import stayready.readiness.application.command.AssignmentProblemStore
import stayready.readiness.application.command.ReviseAssignmentProblemsCommand
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class IdentifyAssignmentProblemsEventHandler(
    private val problems: AssignmentProblemStore,
    private val events: EventStore,
    private val mapper: JsonMapper,
    private val commandBus: CommandBus,
) : EventHandler<CheckCompletedEvent> {
    override fun handle(event: CheckCompletedEvent) {
        if (event.cancelled) return
        val problem = commandBus.execute(ReviseAssignmentProblemsCommand(event)) ?: return
        val ticket = event.work.ticket
        val booking = requireNotNull(event.evidence.reservation).value
        val id = problem.id
        if (!problems.needsDelivery(id, booking.reservationVersion)) return
        val assignment = event.assessment.conditions.getValue("assignment")
        val room = booking.assignments.firstOrNull()?.roomId
        val reason = problem.reason
        val eventId = UUID.randomUUID().toString()
        val type = "AssignmentProblemIdentified"
        val payload =
            mapOf(
                "reservationId" to ticket.reservation,
                "reservationVersion" to booking.reservationVersion,
                "problemId" to id,
                "roomId" to room,
                "checkInDate" to
                    booking.checkInAt
                        .atZone(event.work.zone)
                        .toLocalDate()
                        .toString(),
                "checkOutDate" to booking.checkOutDate.toString(),
                "reasonCode" to reason,
                "observedAt" to requireNotNull(assignment.lastConfirmedAt).toString(),
            )
        val json =
            mapper.writeValueAsString(
                mapOf(
                    "eventId" to eventId,
                    "eventType" to type,
                    "schemaVersion" to 1,
                    "producer" to "readiness",
                    "propertyId" to ticket.property,
                    "sourceId" to ticket.reservation,
                    "sourceVersion" to booking.reservationVersion,
                    "occurredAt" to event.at.toString(),
                    "data" to payload,
                    "causationId" to ticket.id,
                ),
            )
        events.publish(Envelope("readiness", eventId, ticket.property, type, json), event.at) {}
    }
}
