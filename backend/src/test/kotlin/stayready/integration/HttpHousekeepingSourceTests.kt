package stayready.integration

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.change.application.command.toInspection
import stayready.change.domain.Availability
import stayready.change.domain.AvailableRoom
import stayready.change.domain.CandidatePolicy
import stayready.change.domain.CandidateSelection
import stayready.change.domain.StayRequest
import stayready.readiness.application.command.toObservation
import stayready.readiness.domain.Observation
import stayready.readiness.domain.RoomCondition
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.infrastructure.HttpHousekeepingSource
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpHousekeepingSourceTests {
    private val now = Instant.parse("2026-12-16T06:30:00Z")
    private val normal =
        """{"cleaned":true,"inspected":true,"outOfService":false,""" +
            """"assigneeId":"staff","observedAt":"$now","sourceVersion":8}"""
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    val valid = it.requestMethod == "GET" && it.requestHeaders.getFirst("Authorization") == "Bearer token"
                    val (status, body) =
                        when {
                            !valid -> 403 to "{}"
                            it.requestURI.toString() != "/api/v1/properties/p1/rooms/101/condition" -> 404 to "{}"
                            else -> replies.remove()
                        }
                    val bytes = body.toByteArray()
                    it.sendResponseHeaders(status, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
            start()
        }
    private val mapper = JsonMapper()
    private val client =
        HttpServiceClient(
            MockEnvironment()
                .withProperty("E2E_URLS", """{"housekeeping":"http://127.0.0.1:${server.address.port}"}""")
                .withProperty("E2E_TOKENS", """{"worker":"token"}"""),
            mapper,
        )
    private val source = HttpHousekeepingSource(client, mapper)

    @AfterEach
    fun close() {
        server.stop(0)
        client.close()
    }

    @Test
    fun s04RetainsIndependentFlagsAndNullableFields() {
        val room = RoomCondition("101", true, true, false, "staff")
        for ((field, expected) in listOf("cleaned" to room.copy(cleaned = false), "inspected" to room.copy(inspected = false))) {
            replies.add(200 to normal.replace("\"$field\":true", "\"$field\":false"))
            assertEquals(Observation(expected, now, 8), source.condition("p1", "101")?.toObservation())
        }
        replies.add(200 to normal.replace("false", "true").replace("\"staff\"", "null").replace(":8}", ":null}"))
        assertEquals(Observation(room.copy(outOfService = true, assigneeId = null), now), source.condition("p1", "101")?.toObservation())
    }

    @Test
    fun s04MissingAndMalformedAreUnknown() {
        assertNull(source.condition("p2", "101"))
        for (body in listOf(normal.replace("assigneeId", "missing"), normal.replace("false", "0"), normal.replace("$now", "invalid"))) {
            replies.add(200 to body)
            assertNull(source.condition("p1", "101"))
        }
    }

    @Test
    fun tc48SeparatesOutageRecoveryAndFailedInspection() {
        val day = LocalDate.parse("2026-12-16")
        val stay = StayRequest("p1", "G", day, day.plusDays(2), null)
        val rooms = Availability(stay, now, listOf(AvailableRoom("p1", "101", "G", day, stay.checkOut)), true)

        fun select(): CandidateSelection {
            val record = source.condition("p1", "101")
            val inspections = if (record == null) emptyMap() else mapOf(record.roomId to record.toInspection())
            return CandidatePolicy().select(stay, rooms, inspections, now)
        }
        replies.add(503 to "{}")
        replies.add(200 to normal)
        replies.add(200 to normal.replace("\"inspected\":true", "\"inspected\":false"))
        assertEquals(CandidateSelection(emptyList(), "candidate-source-unknown"), select())
        assertEquals(CandidateSelection(listOf("101"), null), select())
        assertEquals(CandidateSelection(emptyList(), "no-eligible-room"), select())
    }
}
