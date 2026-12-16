package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.EventStore
import stayready.dispatch.application.Command
import stayready.dispatch.application.OperationLedger
import stayready.readiness.application.command.CheckEffect
import stayready.readiness.application.command.HousekeepingDelays
import stayready.readiness.application.command.ReviseHousekeepingProblemsCommand
import stayready.readiness.application.command.ReviseHousekeepingProblemsCommandHandler
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleHousekeepingAlertEventHandler(
    private val delays: HousekeepingDelays,
    private val operations: OperationLedger,
    private val events: EventStore,
    private val mapper: JsonMapper,
    private val revise: ReviseHousekeepingProblemsCommandHandler,
) : CheckEffect {
    override fun handle(event: CheckCompletedEvent) {
        val problem = revise.execute(ReviseHousekeepingProblemsCommand(event)) ?: return
        val ticket = event.work.ticket
        val booking = requireNotNull(event.evidence.reservation).value
        val version = requireNotNull(booking.assignmentVersion)
        val room = requireNotNull(event.evidence.housekeeping).value
        val priority = event.advice.priority
        if (priority == "normal" || room.assigneeId.isNullOrBlank()) return
        val target = "${problem.id}:$priority"
        val details =
            mapOf(
                "reservationId" to ticket.reservation,
                "roomId" to room.roomId,
                "problemId" to problem.id,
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
