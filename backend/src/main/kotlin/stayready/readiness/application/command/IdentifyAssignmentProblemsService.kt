package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class IdentifyAssignmentProblemsService(
    private val problems: AssignmentProblemStore,
    private val events: EventStore,
    private val mapper: JsonMapper,
) : CheckEffect {
    override fun apply(check: CompletedCheck) {
        val ticket = check.work.ticket
        val assignment = check.assessment.conditions.getValue("assignment")
        if (assignment.status == "met") {
            problems.resolve(ticket, check.at)
            return
        }
        if (assignment.status != "unmet") return
        val reason = assignment.reasonCode ?: return
        val booking = check.evidence.reservation?.value ?: return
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
                        .atZone(check.work.zone)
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
                    "occurredAt" to check.at.toString(),
                    "data" to payload,
                    "causationId" to ticket.id,
                ),
            )
        events.publish(Envelope("readiness", eventId, ticket.property, type, json), check.at) {
            if (previous == null) problems.open(problem, id, check.at)
        }
    }
}
