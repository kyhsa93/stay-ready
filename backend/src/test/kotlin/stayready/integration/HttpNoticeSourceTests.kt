package stayready.integration

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.readiness.application.command.toNoticeObservation
import stayready.readiness.domain.AccessGrant
import stayready.readiness.domain.Observation
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ReadinessPolicy
import stayready.readiness.domain.Reservation
import stayready.readiness.domain.RoomCondition
import stayready.readiness.domain.RoomPeriod
import stayready.shared.http.application.Snapshot
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.NoticeRecord
import stayready.shared.integration.infrastructure.HttpNoticeSource
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpNoticeSourceTests {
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
                .withProperty("E2E_URLS", """{"messaging":"http://127.0.0.1:${server.address.port}"}""")
                .withProperty("E2E_TOKENS", """{"worker":"token"}"""),
            mapper,
        )
    private val source = HttpNoticeSource(client, mapper)
    private val now = Instant.parse("2026-12-16T06:30:00Z")
    private val sent = """{"operationKey":"k","roomId":"1205","status":"succeeded","noticeId":"n","dispatchedAt":"$now"}"""
    private val pending = """{"operationKey":"p","roomId":"1205","status":"pending"}"""
    private val failed = """{"operationKey":"f","roomId":"1205","status":"failed","retryable":false}"""
    private val base = "/api/v1/properties/p1/notices?reservationId=A&assignmentVersion="

    @AfterEach
    fun close() {
        server.stop(0)
        client.close()
    }

    private fun page(
        id: String,
        items: String,
        more: Boolean = false,
    ): Pair<Int, String> {
        val cursor = if (more) "\"a+b\"" else "null"
        return 200 to """{"sourceVersion":3,"observedAt":"$now","snapshotId":"$id","items":[$items],"nextCursor":$cursor}"""
    }

    @Test
    fun tc22OnlyCurrentAssignmentSuccessCanCompleteReadiness() {
        val start = LocalDate.parse("2026-12-16")
        val stay = RoomPeriod("1205", start, start.plusDays(2))
        val reservation = Reservation("A", "confirmed", 12, now.plusSeconds(1800), stay.endsOn, "G", 8, listOf(stay), emptyList())

        fun assess(
            version: Long,
            items: String,
        ): String {
            replies.add(page("s", items))
            val evidence =
                ReadinessEvidence(
                    Observation(reservation, now),
                    Observation(RoomCondition("1205", true, true, false, "staff"), now),
                    Observation(listOf(AccessGrant("g", "1205", 8, "active")), now),
                    source.notices("p1", "A", version).toNoticeObservation(),
                )
            assertEquals("$base$version", requests.remove())
            return ReadinessPolicy().assess(evidence, now, ZoneId.of("Asia/Seoul")).readiness
        }
        assertEquals("not-ready", assess(7, sent))
        assertEquals("not-ready", assess(8, sent.replace("1205", "1203")))
        assertEquals("not-ready", assess(8, pending))
        assertEquals("not-ready", assess(8, failed))
        assertEquals("ready", assess(8, sent))
    }

    @Test
    fun s06PreservesFailuresAndSeparatesEmptyResults() {
        for (retryable in listOf(false, true)) {
            replies.add(page("s", failed.replace("false", retryable.toString())))
            val record = NoticeRecord("f", "1205", 8, "failed", retryable = retryable)
            assertEquals(Snapshot.Complete("s", 3, now, listOf(record)), source.notices("p1", "A", 8))
        }
        replies.add(page("empty", ""))
        assertEquals(emptyList(), source.notices("p1", "A", 8).toNoticeObservation()?.value)
    }

    @Test
    fun tc43RestartsFromFirstPageAndRejectsInvalidResults() {
        replies.add(page("old", failed, true))
        replies.add(409 to "{}")
        replies.add(page("new", pending, true))
        replies.add(page("new", sent))
        val items = listOf(NoticeRecord("p", "1205", 8, "pending"), NoticeRecord("k", "1205", 8, "succeeded", "n", now))
        assertEquals(Snapshot.Complete("new", 3, now, items), source.notices("p1", "A", 8))
        val first = base + "8"
        val next = "$first&cursor=a%2Bb"
        assertEquals(listOf(first, next, first, next), requests.toList())
        val failures =
            listOf(
                503 to "{}",
                page("different", sent),
                page("s", sent.replace("noticeId", "missing")),
                page("s", sent.replace("{", "{\"assignmentVersion\":7,")),
                page("s", failed.replace("false", "0")),
            )
        for (failure in failures) {
            repeat(2) {
                replies.add(page("s", pending, true))
                replies.add(failure)
            }
            assertNull(source.notices("p1", "A", 8).toNoticeObservation())
        }
    }
}
