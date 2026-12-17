package stayready.integration

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.readiness.application.command.toGrantObservation
import stayready.readiness.domain.AccessGrant
import stayready.readiness.domain.Observation
import stayready.shared.http.application.Snapshot
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.application.GrantRecord
import stayready.shared.integration.infrastructure.HttpGrantSource
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class HttpGrantSourceTests {
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val requests = ConcurrentLinkedQueue<String>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    requests.add(it.requestURI.toString())
                    val valid = it.requestMethod == "GET" && it.requestHeaders.getFirst("Authorization") == "Bearer token"
                    val (status, body) = if (valid) replies.remove() else 403 to "{}"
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
                .withProperty("E2E_URLS", """{"access":"http://127.0.0.1:${server.address.port}"}""")
                .withProperty("E2E_TOKENS", """{"worker":"token"}"""),
            mapper,
        )
    private val pageSize = GrantPageSize()
    private val source = HttpGrantSource(client, mapper, pageSize)
    private val time = Instant.parse("2026-12-16T06:30:00Z")
    private val base = "/api/v1/properties/p1/grants?reservationId=A"
    private val revoked = """{"grantId":"g1","roomId":"1203","assignmentVersion":7,"status":"revoked"}"""
    private val active = """{"grantId":"g2","roomId":"1203","assignmentVersion":7,"status":"active"}"""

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
        return 200 to """{"sourceVersion":3,"observedAt":"$time","snapshotId":"$id","items":[$items],"nextCursor":$cursor}"""
    }

    @Test
    fun s05FilteredEmptyAndRevokedAreConfirmed() {
        replies.add(page("seven", revoked))
        replies.add(page("eight", ""))
        val expected = AccessGrant("g1", "1203", 7, "revoked")
        assertEquals(Observation(listOf(expected), time, 3), source.grants("p1", "A", 7).toGrantObservation())
        assertEquals(Observation(emptyList<AccessGrant>(), time, 3), source.grants("p1", "A", 8).toGrantObservation())
        assertEquals(listOf("$base&assignmentVersion=7&limit=50", "$base&assignmentVersion=8&limit=50"), requests.toList())
    }

    @Test
    fun tc43OnlyFinalSnapshotCanEstablishOutstandingGrants() {
        pageSize.limit = 1
        replies.add(page("old", revoked.replace("g1", "stale"), true))
        replies.add(409 to "{}")
        replies.add(page("new", revoked, true))
        replies.add(page("new", active))
        val items = listOf(GrantRecord("g1", "1203", 7, "revoked"), GrantRecord("g2", "1203", 7, "active"))
        assertEquals(Snapshot.Complete("new", 3, time, items), source.grants("p1", "A"))
        val first = "$base&limit=1"
        val next = "$first&cursor=a%2Bb"
        assertEquals(listOf(first, next, first, next), requests.toList())
    }

    @Test
    fun tc37IncompleteOrInvalidReadsNeverConfirmAnEmptyList() {
        for (failure in listOf(503 to "{}", page("different", ""), page("s", active.replace("active", "unknown")))) {
            repeat(2) {
                replies.add(page("s", revoked, true))
                replies.add(failure)
            }
            val result = source.grants("p1", "A")
            assertEquals(Snapshot.Unknown, result)
            assertNull(result.toGrantObservation())
        }
        repeat(2) { replies.add(page("wrong-version", active)) }
        assertEquals(Snapshot.Unknown, source.grants("p1", "A", 8))
        assertFailsWith<IllegalArgumentException> { pageSize.limit = 0 }
        assertFailsWith<IllegalArgumentException> { pageSize.limit = 101 }
    }
}
