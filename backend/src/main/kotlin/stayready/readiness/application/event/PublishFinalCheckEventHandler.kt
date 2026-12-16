package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.readiness.application.command.CancellationEffect
import stayready.readiness.application.command.CheckEffect
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PublishFinalCheckEventHandler(
    private val events: EventStore,
    private val mapper: JsonMapper,
) : CheckEffect,
    CancellationEffect {
    override fun handle(event: CheckCompletedEvent) {
        val notice = event.work.noticeId ?: return
        val ticket = event.work.ticket
        val version = ticket.assignmentVersion ?: return
        val booking = event.evidence.reservation?.value
        if (booking != null && booking.status != "cancelled" && booking.assignmentVersion != version) return
        val reasons =
            event.assessment.conditions.values
                .filter { it.status != "met" }
                .mapNotNull { it.reasonCode }
                .distinct()
        val data =
            mapOf(
                "reservationId" to ticket.reservation,
                "checkId" to ticket.id,
                "assignmentVersion" to version,
                "noticeId" to notice,
                "readiness" to event.assessment.readiness,
                "reasonCodes" to reasons,
                "checkGeneration" to ticket.generation,
                "checkedAt" to event.at.toString(),
            )
        val id = UUID.randomUUID().toString()
        val type = "ReadinessCheckCompleted"
        val json =
            mapper.writeValueAsString(
                mapOf(
                    "eventId" to id,
                    "schemaVersion" to 1,
                    "producer" to "readiness",
                    "propertyId" to ticket.property,
                    "eventType" to type,
                    "sourceId" to ticket.reservation,
                    "sourceVersion" to ticket.generation,
                    "occurredAt" to event.at.toString(),
                    "causationId" to ticket.id,
                    "data" to data,
                ),
            )
        events.publish(Envelope("readiness", id, ticket.property, type, json), event.at) {}
    }
}
