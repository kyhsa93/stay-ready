package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.readiness.application.command.AssignmentProblem
import stayready.readiness.application.command.AssignmentProblemStore
import stayready.readiness.application.command.CheckEffect
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class IdentifyAssignmentProblemsEventHandler(
    private val problems: AssignmentProblemStore,
    private val events: EventStore,
    private val mapper: JsonMapper,
) : CheckEffect {
    override fun handle(event: CheckCompletedEvent) {
        val ticket = event.work.ticket
        val assignment = event.assessment.conditions.getValue("assignment")
        if (assignment.status == "met") {
            problems.resolve(ticket, event.at)
            return
        }
        if (assignment.status != "unmet") return
        val reason = assignment.reasonCode ?: return
        val booking = event.evidence.reservation?.value ?: return
        val room = booking.assignments.firstOrNull()?.roomId
        val problem = AssignmentProblem(ticket.property, ticket.reservation, room, reason)
        val previous = problems.existing(problem)
        if (previous != null && !problems.needsDelivery(previous, booking.reservationVersion)) return
        val id = previous ?: UUID.randomUUID().toString()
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
        events.publish(Envelope("readiness", eventId, ticket.property, type, json), event.at) {
            if (previous == null) problems.open(problem, id, event.at)
        }
    }
}
