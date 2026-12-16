package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PublishFinalCheckService(
    private val events: EventStore,
    private val mapper: JsonMapper,
) : CheckEffect,
    CancellationEffect {
    override fun cancel(check: CompletedCheck) = apply(check)

    override fun apply(check: CompletedCheck) {
        val notice = check.work.noticeId ?: return
        val ticket = check.work.ticket
        val version = ticket.assignmentVersion ?: return
        val booking = check.evidence.reservation?.value
        if (booking != null && booking.status != "cancelled" && booking.assignmentVersion != version) return
        val reasons =
            check.assessment.conditions.values
                .filter { it.status != "met" }
                .mapNotNull { it.reasonCode }
                .distinct()
        val data =
            mapOf(
                "reservationId" to ticket.reservation,
                "checkId" to ticket.id,
                "assignmentVersion" to version,
                "noticeId" to notice,
                "readiness" to check.assessment.readiness,
                "reasonCodes" to reasons,
                "checkGeneration" to ticket.generation,
                "checkedAt" to check.at.toString(),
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
                    "occurredAt" to check.at.toString(),
                    "causationId" to ticket.id,
                    "data" to data,
                ),
            )
        events.publish(Envelope("readiness", id, ticket.property, type, json), check.at) {}
    }
}
