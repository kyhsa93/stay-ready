package stayready.dispatch.infrastructure

import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.CommandGateway
import stayready.dispatch.application.CommandReply
import stayready.dispatch.application.CommandResult
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.version
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.format.DateTimeParseException

@Component
class HttpCommandGateway(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
) : CommandGateway {
    override fun submit(attempt: Attempt) = exchange(attempt, submit = true)

    override fun lookup(attempt: Attempt) = exchange(attempt, submit = false)

    private fun exchange(
        attempt: Attempt,
        submit: Boolean,
    ): CommandReply {
        require(attempt.number >= 0)
        val command = attempt.command
        val (service, resource) =
            when (command.kind) {
                "assignment-change" -> "pms" to listOf("reservations", command.reservation, "assignment-changes")
                "access-revocation" -> "access" to listOf("access-revocations")
                "access-grant" -> "access" to listOf("access-grants")
                "guest-notice" -> "messaging" to listOf("guest-notices")
                "housekeeping-alert" -> "housekeeping" to listOf("housekeeping-alerts")
                else -> throw IllegalArgumentException("지원하지 않는 외부 명령입니다.")
            }
        val path = resource + attempt.key
        val response =
            when {
                !submit -> {
                    client.exchange(service, command.property, path)
                }

                attempt.number == 0L -> {
                    client.exchange(service, command.property, path, method = "PUT", body = command.json)
                }

                else -> {
                    client
                        .exchange(service, command.property, path + listOf("retry-attempts", attempt.number.toString()), method = "PUT")
                }
            } ?: return CommandReply.Unknown
        if (submit && response.notSentReason != null) return CommandReply.NotSent(response.notSentReason)
        return when (response.status) {
            200 -> receipt(attempt, response.body)
            201 -> if (submit) receipt(attempt, response.body) else CommandReply.Unknown
            404 -> if (!submit) CommandReply.NotReceived else CommandReply.Rejected(404)
            409 -> CommandReply.Conflict
            400, 401, 403 -> CommandReply.Rejected(response.status)
            else -> CommandReply.Unknown
        }
    }

    private fun receipt(
        attempt: Attempt,
        body: String,
    ): CommandReply =
        try {
            val node = mapper.readTree(body)
            require(node.fieldText("id") == attempt.key)
            val number = requireNotNull(node.version("lastAttemptNo"))
            val updatedAt = Instant.parse(node.fieldText("updatedAt"))
            val result =
                when (node.fieldText("status")) {
                    "pending" -> {
                        CommandResult.Pending
                    }

                    "succeeded" -> {
                        validateSuccess(attempt, node)
                        CommandResult.Succeeded(body)
                    }

                    "failed" -> {
                        val retryable = node.required("retryable")
                        require(retryable.isBoolean)
                        CommandResult.Failed(node.fieldText("reasonCode"), retryable.asBoolean())
                    }

                    else -> {
                        throw IllegalArgumentException("알 수 없는 작업 상태입니다.")
                    }
                }
            CommandReply.Confirmed(number, updatedAt, result)
        } catch (_: JacksonException) {
            CommandReply.Unknown
        } catch (_: IllegalArgumentException) {
            CommandReply.Unknown
        } catch (_: DateTimeParseException) {
            CommandReply.Unknown
        }

    private fun validateSuccess(
        attempt: Attempt,
        node: JsonNode,
    ) {
        when (attempt.command.kind) {
            "assignment-change" -> {
                require(node.fieldText("roomId") == mapper.readTree(attempt.command.json).fieldText("roomId"))
                requireNotNull(node.version("reservationVersion"))
                requireNotNull(node.version("assignmentVersion"))
            }

            "access-revocation" -> {
                require(node.fieldText("grantId") == attempt.command.target)
            }

            "access-grant" -> {
                node.fieldText("grantId")
            }

            "guest-notice" -> {
                node.fieldText("noticeId")
            }
        }
    }
}
