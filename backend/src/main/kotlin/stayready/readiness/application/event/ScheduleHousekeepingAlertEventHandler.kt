package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.dispatch.application.Command
import stayready.dispatch.application.OperationLedger
import stayready.readiness.application.command.CheckEffect
import stayready.readiness.application.command.HousekeepingDelays
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleHousekeepingAlertEventHandler(
    private val delays: HousekeepingDelays,
    private val operations: OperationLedger,
    private val events: EventStore,
    private val mapper: JsonMapper,
) : CheckEffect {
    override fun handle(event: CheckCompletedEvent) {
        val ticket = event.work.ticket
        val conditions = event.assessment.conditions
        val assignment = conditions.getValue("assignment")
        if (assignment.status == "unknown") return
        val housekeeping = conditions.getValue("housekeeping")
        if (assignment.status != "met" || housekeeping.status == "met") {
            delays.resolve(ticket, event.at)
            return
        }
        if (housekeeping.status != "unmet") return
        val booking = event.evidence.reservation?.value ?: return
        val version = booking.assignmentVersion ?: return
        val room = event.evidence.housekeeping?.value ?: return
        delays.resolve(ticket, event.at, version)
        val problem = delays.open(ticket, version, event.at)
        val priority = event.advice.priority
        if (priority == "normal" || room.assigneeId.isNullOrBlank()) return
        val target = "$problem:$priority"
        val details =
            mapOf(
                "reservationId" to ticket.reservation,
                "roomId" to room.roomId,
                "problemId" to problem,
                "priority" to priority,
            )
        val body = mapper.writeValueAsString(details + ("checkInAt" to booking.checkInAt.toString()))
        val command =
            Command(ticket.property, ticket.reservation, "housekeeping-alert", version, target, body, generation = ticket.generation)
        val key = operations.schedule(command, event.at) ?: return
        if (delays.published(key)) return
        val type = "HousekeepingAlertBecameDue"
        val json =
            mapper.writeValueAsString(
                mapOf(
                    "eventId" to key,
                    "eventType" to type,
                    "schemaVersion" to 1,
                    "producer" to "readiness",
                    "propertyId" to ticket.property,
                    "sourceId" to ticket.reservation,
                    "sourceVersion" to booking.reservationVersion,
                    "occurredAt" to event.at.toString(),
                    "causationId" to ticket.id,
                    "data" to details + mapOf("operationKey" to key, "reservationVersion" to booking.reservationVersion),
                ),
            )
        events.publish(Envelope("readiness", key, ticket.property, type, json), event.at) {}
    }
}
