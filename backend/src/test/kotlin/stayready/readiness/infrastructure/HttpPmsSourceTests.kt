package stayready.readiness.infrastructure

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.change.domain.AvailableRoom
import stayready.change.domain.StayRequest
import stayready.change.infrastructure.AvailabilityAdapterImpl
import stayready.readiness.application.adapter.Arrival
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.domain.RoomPeriod
import stayready.shared.http.application.Snapshot
import stayready.shared.http.infrastructure.HttpServiceClient
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class HttpPmsSourceTests {
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val requests = ConcurrentLinkedQueue<String>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    requests.add(it.requestURI.toString())
                    val (status, body) =
                        if (it.requestMethod == "GET" && it.requestHeaders.getFirst("Authorization") == "Bearer token") {
                            replies.remove()
                        } else {
                            403 to "{}"
                        }
                    val bytes = body.toByteArray()
                    it.sendResponseHeaders(status, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
            start()
        }
    private val mapper = JsonMapper.builder().build()
    private val client =
        HttpServiceClient(
            MockEnvironment()
                .withProperty("E2E_URLS", """{"pms":"http://127.0.0.1:${server.address.port}"}""")
                .withProperty("E2E_TOKENS", """{"worker":"token"}"""),
            mapper,
        )
    private val pms = PmsAdapterImpl(client, mapper)
    private val day = LocalDate.parse("2026-12-16")
    private val time = Instant.parse("2026-12-16T06:00:00Z")
    private val metadata = """"sourceVersion":3,"observedAt":"$time""""
    private val arrival =
        """"id":"A","status":"confirmed","reservationVersion":3,"checkInAt":"$time",""" +
            """"checkOutDate":"2026-12-18","requiredRoomGrade":"G""""

    @AfterEach
    fun close() {
        server.stop(0)
        client.close()
    }

    private fun page(
        id: String,
        item: String,
        cursor: String = "null",
    ) = 200 to """{$metadata,"snapshotId":"$id","nextCursor":$cursor,"items":[$item]}"""

    @Test
    fun s01ReadsOnlyTheReplacementSnapshot() {
        replies.add(page("old", "{$arrival}", "\"a+b\""))
        replies.add(409 to "{}")
        replies.add(page("new", "{$arrival}", "\"next\""))
        replies.add(page("new", "{$arrival}".replace("confirmed", "cancelled").replace("\"A\"", "\"B\"")))
        val first = Arrival("A", "confirmed", 3, time, day.plusDays(2), "G")
        val expected = listOf(first, first.copy(id = "B", status = "cancelled"))
        assertEquals(Snapshot.Complete("new", 3, time, expected), pms.arrivals("p1", day))
        val base = "/api/v1/properties/p1/reservations?arrivalDate=$day"
        assertEquals(listOf(base, "$base&cursor=a%2Bb", base, "$base&cursor=next"), requests.toList())
    }

    @Test
    fun s02PreservesPartialAssignmentAndOverlap() {
        val segment = """{"roomId":"101","startsOn":"$day","endsOn":"2026-12-17"}"""
        replies.add(200 to """{$metadata,$arrival,"assignmentVersion":2,"assignments":[$segment],"overlaps":[$segment]}""")
        val result = assertIs<GetReservationResult.Found>(pms.reservation("p1", "A")).observation
        assertEquals("/api/v1/properties/p1/reservations/A", requests.single())
        assertEquals(3L, result.sourceVersion)
        assertEquals(time, result.observedAt)
        assertEquals(2L, result.value.assignmentVersion)
        assertEquals(listOf(RoomPeriod("101", day, day.plusDays(1))), result.value.assignments)
        assertEquals(result.value.assignments, result.value.overlaps)
    }

    @Test
    fun s02UnassignedIsDistinctFromMissingAndUnknown() {
        val empty = """{$metadata,$arrival,"assignmentVersion":null,"assignments":[],"overlaps":[]}"""
        replies.add(200 to empty)
        val found = assertIs<GetReservationResult.Found>(pms.reservation("p1", "A")).observation
        assertNull(found.value.assignmentVersion)
        assertEquals(emptyList(), found.value.assignments)
        replies.add(404 to "{}")
        assertEquals(GetReservationResult.Missing, pms.reservation("p1", "A"))
        val failures = listOf(503 to "{}", 200 to "{", 200 to empty.replace("overlaps", "missing"), 200 to empty.replace("\"A\"", "\"B\""))
        for (reply in failures) {
            replies.add(reply)
            assertEquals(GetReservationResult.Unknown, pms.reservation("p1", "A"))
        }
    }

    @Test
    fun s03AvailabilityUsesFullRequestedPeriodAndDiscardsIncompleteReads() {
        val source = AvailabilityAdapterImpl(client, mapper)
        val stay = StayRequest("p2", "G +", day, day.plusDays(2), null)
        val room = """{"roomId":"101","grade":"G +"}"""
        repeat(2) {
            replies.add(page("partial", room, "\"next\""))
            replies.add(503 to "{}")
        }
        assertNull(source.available(stay))
        replies.add(page("empty", ""))
        assertEquals(emptyList(), source.available(stay)?.rooms)
        replies.add(page("all", room))
        assertEquals(listOf(AvailableRoom("p2", "101", "G +", day, stay.checkOut)), source.available(stay)?.rooms)
        assertEquals("/api/v1/properties/p2/available-rooms?grade=G%20%2B&checkInDate=$day&checkOutDate=2026-12-18", requests.last())
    }
}
