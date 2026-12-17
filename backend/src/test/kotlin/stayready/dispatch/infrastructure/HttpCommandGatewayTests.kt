package stayready.dispatch.infrastructure

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.CommandReply
import stayready.dispatch.application.CommandResult
import stayready.shared.http.infrastructure.HttpServiceClient
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals

class HttpCommandGatewayTests {
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val requests = ConcurrentLinkedQueue<String>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    val body = it.requestBody.readAllBytes().decodeToString()
                    requests.add("${it.requestMethod} ${it.requestURI} $body")
                    val valid =
                        it.requestHeaders.getFirst("Authorization") == "Bearer token" &&
                            (body.isEmpty() || it.requestHeaders.getFirst("Content-Type") == "application/json")
                    val (status, response) = if (valid) replies.remove() else 403 to "{}"
                    if (status != 0) {
                        val bytes = response.toByteArray()
                        it.sendResponseHeaders(status, bytes.size.toLong())
                        it.responseBody.write(bytes)
                    }
                }
            }
            start()
        }
    private val mapper = JsonMapper()
    private val time = Instant.parse("2026-12-16T06:30:00Z")
    private val base = "/api/v1/properties/p1/"
    private val dates = """"checkInDate":"2026-12-16","checkOutDate":"2026-12-18""""
    private val input = """{"roomId":"1205","reservationId":"A","assignmentVersion":8,$dates}"""
    private val attempt = Attempt("k", 0, Command("p1", "A", "access-grant", 8, "1205", input))

    private fun client(service: String) =
        HttpServiceClient(
            MockEnvironment()
                .withProperty("E2E_URLS", """{"$service":"http://127.0.0.1:${server.address.port}"}""")
                .withProperty("E2E_TOKENS", """{"worker":"token"}"""),
            mapper,
        )

    @AfterEach
    fun close() {
        server.stop(0)
    }

    private fun receipt(
        status: String,
        fields: String = "",
        number: Int = 0,
    ) = """{"id":"k","updatedAt":"$time","lastAttemptNo":$number,"status":"$status"$fields}"""

    @Test
    fun b02To06UseOriginalBodyAndResourceForPutLookupAndRetry() {
        fun verify(
            service: String,
            kind: String,
            path: String,
            fields: String,
            target: String = "1205",
        ) {
            val payload =
                when (kind) {
                    "assignment-change" -> {
                        """{"expectedReservationVersion":12,"proposalId":"q1","roomId":"1205",$dates}"""
                    }

                    "access-revocation" -> {
                        """{"reservationId":"A","assignmentVersion":7,"roomId":"1203","grantId":"g1"}"""
                    }

                    "guest-notice" -> {
                        """{"reservationId":"A","assignmentVersion":8,"roomId":"1205","noticeKind":"room-change"}"""
                    }

                    "housekeeping-alert" -> {
                        """{"problemId":"d","reservationId":"A","roomId":"1205",""" +
                            """"priority":"urgent","checkInAt":"$time"}"""
                    }

                    else -> {
                        input
                    }
                }
            val initial = attempt.copy(command = attempt.command.copy(kind = kind, target = target, json = payload))
            val retry = initial.copy(number = 1)
            val success = receipt("succeeded", fields, 1)
            val pending = receipt("pending")
            val failed = receipt("failed", ""","reasonCode":"busy","retryable":true""")
            val resource = "$base$path/k"
            client(service).use {
                val gateway = HttpCommandGateway(it, mapper)
                replies.add(201 to pending)
                replies.add(200 to pending)
                replies.add(200 to failed)
                replies.add(201 to success)
                replies.add(200 to success)
                replies.add(200 to success)
                val accepted = CommandReply.Confirmed(0, time, CommandResult.Pending)
                assertEquals(accepted, gateway.submit(initial))
                assertEquals(accepted, gateway.submit(initial))
                assertEquals(CommandReply.Confirmed(0, time, CommandResult.Failed("busy", true)), gateway.lookup(initial))
                val confirmed = CommandReply.Confirmed(1, time, CommandResult.Succeeded(success))
                assertEquals(confirmed, gateway.submit(retry))
                assertEquals(confirmed, gateway.submit(retry))
                assertEquals(confirmed, gateway.lookup(retry))
                repeat(2) { assertEquals("PUT $resource $payload", requests.remove()) }
                assertEquals("GET $resource ", requests.remove())
                repeat(2) { assertEquals("PUT $resource/retry-attempts/1 ", requests.remove()) }
                assertEquals("GET $resource ", requests.remove())
            }
        }
        val assignment = ""","roomId":"1205","reservationVersion":13,"assignmentVersion":8"""
        verify("pms", "assignment-change", "reservations/A/assignment-changes", assignment, "q1")
        verify("access", "access-revocation", "access-revocations", ""","grantId":"g1"""", "g1")
        verify("access", "access-grant", "access-grants", ""","grantId":"g2"""")
        verify("messaging", "guest-notice", "guest-notices", ""","noticeId":"n1"""")
        verify("housekeeping", "housekeeping-alert", "housekeeping-alerts", "")
    }

    @Test
    fun c04OnlyLookup404ConfirmsNonReceipt() {
        client("access").use {
            val gateway = HttpCommandGateway(it, mapper)
            replies.add(0 to "")
            replies.add(503 to "{}")
            replies.add(404 to "{}")
            replies.add(404 to "{}")
            assertEquals(CommandReply.Unknown, gateway.submit(attempt))
            assertEquals(CommandReply.Unknown, gateway.lookup(attempt))
            assertEquals(CommandReply.NotReceived, gateway.lookup(attempt))
            assertEquals(CommandReply.Rejected(404), gateway.submit(attempt.copy(number = 1)))
        }
    }

    @Test
    fun c06ConflictAndRejectionAreNotConfirmedFailures() {
        client("access").use {
            val gateway = HttpCommandGateway(it, mapper)
            val failure = receipt("failed", ""","reasonCode":"denied","retryable":false""")
            replies.add(409 to "{}")
            replies.add(403 to "{}")
            replies.add(200 to failure)
            assertEquals(CommandReply.Conflict, gateway.submit(attempt.copy(number = 2)))
            assertEquals(CommandReply.Rejected(403), gateway.submit(attempt))
            assertEquals(CommandReply.Confirmed(0, time, CommandResult.Failed("denied", false)), gateway.lookup(attempt))
            val invalid =
                listOf("{", receipt("succeeded"), receipt("failed"), failure.replace("\"k\"", "\"wrong\""), receipt("pending", number = -1))
            for (body in invalid) {
                replies.add(200 to body)
                assertEquals(CommandReply.Unknown, gateway.lookup(attempt))
            }
        }
    }
}
