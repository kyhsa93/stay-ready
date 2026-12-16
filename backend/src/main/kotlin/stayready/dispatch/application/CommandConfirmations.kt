package stayready.dispatch.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.delivery.application.HistoricalWebhook
import stayready.platform.application.fieldText
import stayready.platform.application.version
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

data class Confirmation(
    val attempt: Attempt,
    val outcome: Outcome,
)

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CommandConfirmations(
    private val ledger: OperationLedger,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : HistoricalWebhook {
    override fun record(event: Envelope) {
        val (attempt, outcome) = match(event) ?: return
        ledger.record(attempt.key, attempt.number, outcome, clock.instant())
    }

    fun match(event: Envelope): Confirmation? {
        val root = mapper.readTree(event.json)
        val data = root.required("data")
        if (!data.has("operationKey")) return null
        val key = data.fieldText("operationKey")
        val active = ledger.active(key) ?: return null
        val command = active.command
        if (command.property != event.propertyId || command.reservation != data.path("reservationId").asString("")) return null
        val request = mapper.readTree(command.json)
        val room = data.path("roomId")
        if (!room.isString || request.path("roomId") != room) return null
        val fields =
            when (command.kind) {
                "assignment-change" -> {
                    if (event.producer != "pms" || event.eventType != "AssignmentChanged" || request.path("proposalId").asString("") !=
                        command.target ||
                        request.version("expectedReservationVersion") != command.basis ||
                        data.fieldText("reservationId") != root.fieldText("sourceId") ||
                        data.required("checkInDate") != request.path("checkInDate") || data.required("checkOutDate") !=
                        request.path("checkOutDate") ||
                        requireNotNull(data.version("reservationVersion")) <= command.basis
                    ) {
                        return null
                    }
                    listOf("roomId", "reservationVersion", "assignmentVersion")
                }

                "access-grant", "access-revocation" -> {
                    val revoke = command.kind == "access-revocation"
                    val expected = if (revoke) "AccessGrantRevoked" else "AccessGrantPrepared"
                    if (event.producer != "access" || event.eventType != expected || !matchesAssignment(command, request, data) ||
                        root.fieldText("sourceId") != data.fieldText("grantId")
                    ) {
                        return null
                    }
                    if (revoke &&
                        (request.path("grantId") != data.required("grantId") || data.fieldText("grantId") != command.target)
                    ) {
                        return null
                    }
                    if (!revoke && room.asString() != command.target) return null
                    listOf("grantId")
                }

                "guest-notice" -> {
                    if (event.producer != "messaging" || event.eventType != "GuestNoticeDispatched" ||
                        !matchesAssignment(command, request, data) ||
                        root.fieldText("sourceId") != data.fieldText("noticeId") || room.asString() != command.target
                    ) {
                        return null
                    }
                    listOf("noticeId")
                }

                else -> {
                    return null
                }
            }
        val result =
            mapper
                .createObjectNode()
                .put("id", key)
                .put("lastAttemptNo", active.number)
                .put("updatedAt", root.fieldText("occurredAt"))
                .put("status", "succeeded")
        for (field in fields) result.set(field, data.required(field))
        return Confirmation(active, Outcome("succeeded", mapper.writeValueAsString(result)))
    }

    private fun matchesAssignment(
        command: Command,
        request: JsonNode,
        data: JsonNode,
    ): Boolean =
        request.path("reservationId") == data.required("reservationId") && request.version("assignmentVersion") == command.basis &&
            data.version("assignmentVersion") == command.basis
}
