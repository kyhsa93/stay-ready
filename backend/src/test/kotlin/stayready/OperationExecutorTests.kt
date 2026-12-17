package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.mysql.MySQLContainer
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchControl
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.dispatch.application.command.ExecuteOperationCommandHandler
import stayready.dispatch.application.command.RecordOperationCommandHandler
import stayready.dispatch.infrastructure.HttpCommandGateway
import stayready.readiness.application.event.ScheduleRecheckEventHandler
import stayready.shared.clock.application.VirtualClock
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.infrastructure.HttpNoticeSource
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OperationExecutorTests {
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val calls = ConcurrentLinkedQueue<String>()
    private val clock = VirtualClock(Instant.parse("2026-12-16T06:00:00Z"))
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    calls.add("${it.requestMethod} ${it.requestURI.toString().removePrefix("/api/v1/properties/p/")}")
                    it.requestBody.readAllBytes()
                    val (status, body) = replies.remove()
                    if (status != 0) {
                        val bytes = body.toByteArray()
                        it.sendResponseHeaders(status, bytes.size.toLong())
                        it.responseBody.write(bytes)
                    }
                }
            }
            start()
        }

    @AfterEach
    fun stop() = server.stop(0)

    private fun advance(seconds: Long) = clock.advance(Duration.ofSeconds(seconds))

    private fun reply(
        key: String,
        n: Int,
        status: String,
        fields: String = "",
    ) {
        replies.add(200 to """{"id":"$key","lastAttemptNo":$n,"updatedAt":"${clock.instant()}","status":"$status"$fields}""")
    }

    private fun failure(
        key: String,
        n: Int,
        retryable: Boolean = true,
    ) = reply(key, n, "failed", ""","reasonCode":"busy","retryable":$retryable""")

    @Test
    fun tc12And28And38() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            AnnotationConfigApplicationContext().use { context ->
                context.environment =
                    MockEnvironment()
                        .withProperty("MYSQL_HOST", mysql.host)
                        .withProperty("MYSQL_PORT", mysql.firstMappedPort.toString())
                        .withProperty("MYSQL_DATABASE", mysql.databaseName)
                        .withProperty("MYSQL_USER", mysql.username)
                        .withProperty("MYSQL_PWD", mysql.password)
                context.register(MySqlConfiguration::class.java)
                context.refresh()
                val jdbc = context.getBean(JdbcTemplate::class.java)
                val tx = context.getBean(Transactions::class.java)
                jdbc.execute(
                    "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_generation BIGINT," +
                        "reservation_version BIGINT,assignment_version BIGINT,reservation_status VARCHAR(20),room_id VARCHAR(20)," +
                        "PRIMARY KEY(property_id,reservation_id))",
                )
                jdbc.execute(
                    "CREATE TABLE operation(operation_key VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                        "change_id VARCHAR(10),kind VARCHAR(30),basis_version BIGINT,target_ref VARCHAR(128)," +
                        "request_json JSON,status VARCHAR(30),created_at DATETIME(6),updated_at DATETIME(6),result_json JSON," +
                        "UNIQUE(property_id,reservation_id,kind,basis_version,target_ref))",
                )
                jdbc.execute(
                    "CREATE TABLE operation_attempt(operation_key VARCHAR(128),attempt_no BIGINT,status VARCHAR(30)," +
                        "scheduled_at DATETIME(6),handed_off_at DATETIME(6),finished_at DATETIME(6),reason_code VARCHAR(128)," +
                        "PRIMARY KEY(operation_key,attempt_no))",
                )
                jdbc.update("INSERT INTO arrival VALUES ('p','A',5,12,8,'confirmed','1205')")
                jdbc.execute(
                    "CREATE TABLE readiness_check(check_id VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                        "generation BIGINT,trigger_kind VARCHAR(20),request_key VARCHAR(128),assignment_version BIGINT," +
                        "notice_id VARCHAR(128),requested_at DATETIME(6),finished_at DATETIME(6),status VARCHAR(20),verdict VARCHAR(20)," +
                        "error_code VARCHAR(128),superseded_by VARCHAR(128),UNIQUE(property_id,reservation_id,generation))",
                )
                jdbc.execute("ALTER TABLE arrival ADD row_version BIGINT DEFAULT 0")
                val url = "http://127.0.0.1:${server.address.port}"
                val env =
                    MockEnvironment()
                        .withProperty("E2E_URLS", """{"access":"$url","messaging":"$url"}""")
                        .withProperty("E2E_TOKENS", """{"worker":"token"}""")
                HttpServiceClient(env, JsonMapper()).use { exercise(jdbc, tx, it) }
            }
        }
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        tx: Transactions,
        client: HttpServiceClient,
    ) {
        val mapper = JsonMapper()
        val ledger = operationLedger(jdbc, tx, eventBusOf())
        val results =
            commandBusOf(
                RecordOperationCommandHandler(
                    ledger,
                    ledger.bus,
                    tx,
                    clock,
                    eventBusOf(ScheduleRecheckEventHandler(ReadinessFixture(jdbc, tx, eventBusOf()).starter(clock), mapper)),
                ),
            )
        val probe =
            object : DispatchControl {
                override fun afterHandoff(attempt: Attempt) {
                    assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                }
            }

        fun worker() =
            commandBusOf(
                ExecuteOperationCommandHandler(
                    ledger,
                    HttpCommandGateway(client, mapper),
                    results,
                    HttpNoticeSource(client, mapper),
                    clock,
                    mapper,
                    controls = listOf(probe),
                ),
            )

        fun schedule(
            target: String,
            kind: String = "access-revocation",
        ): String {
            val command =
                Command(
                    "p",
                    "A",
                    kind,
                    8,
                    target,
                    """{"reservationId":"A","roomId":"1205","assignmentVersion":8,"grantId":"$target"}""",
                )
            return requireNotNull(ledger.schedule(command, clock.instant()))
        }

        fun state(key: String) = jdbc.queryForObject("SELECT status FROM operation WHERE operation_key=?", String::class.java, key)

        fun checks() = jdbc.queryForObject("SELECT COUNT(*) FROM readiness_check", Int::class.java)
        val retry = schedule("g")
        val path = "access-revocations/$retry"
        failure(retry, 0)
        assertTrue(worker().execute(ExecuteOperationCommand()))
        assertEquals("transient-failure", state(retry))
        assertEquals("PUT $path", calls.remove())
        for ((index, delay) in listOf(10L, 30L, 60L).withIndex()) {
            val number = index + 1
            advance(delay - 1)
            assertFalse(worker().execute(ExecuteOperationCommand(retry)))
            advance(1)
            failure(retry, number)
            val jobs = List(2) { CompletableFuture.supplyAsync { worker().execute(ExecuteOperationCommand(retry)) } }
            assertEquals(1, jobs.count { it.get(10, TimeUnit.SECONDS) })
            assertEquals("PUT $path/retry-attempts/$number", calls.remove())
        }
        advance(600)
        assertFalse(worker().execute(ExecuteOperationCommand(retry)))
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM operation_attempt", Int::class.java))
        val id = schedule("old")
        replies.add(0 to "")
        assertTrue(worker().execute(ExecuteOperationCommand(id)))
        assertEquals("unknown", state(id))
        advance(4)
        assertFalse(worker().execute(ExecuteOperationCommand(id)))
        advance(1)
        replies.add(503 to "{}")
        assertTrue(worker().execute(ExecuteOperationCommand(id)))
        advance(59)
        assertFalse(worker().execute(ExecuteOperationCommand(id)))
        advance(1)
        replies.add(404 to "{}")
        reply(id, 0, "pending")
        assertTrue(worker().execute(ExecuteOperationCommand(id)))
        assertEquals("in-flight", state(id))
        advance(59)
        assertFalse(worker().execute(ExecuteOperationCommand(id)))
        advance(1)
        reply(id, 0, "succeeded", ""","grantId":"old"""")
        assertTrue(worker().execute(ExecuteOperationCommand(id)))
        assertEquals("succeeded", state(id))
        assertFalse(worker().execute(ExecuteOperationCommand(id)))
        assertEquals(1, checks())
        assertEquals(listOf("PUT", "GET", "GET", "PUT", "GET").map { "$it access-revocations/$id" }, calls.toList())
        calls.clear()
        val permanent = schedule("bad")
        failure(permanent, 0, false)
        assertTrue(worker().execute(ExecuteOperationCommand(permanent)))
        assertEquals("permanent-failure", state(permanent))
        advance(300)
        assertFalse(worker().execute(ExecuteOperationCommand(permanent)))
        val lost = schedule("lost")
        failure(lost, 0)
        assertTrue(worker().execute(ExecuteOperationCommand(lost)))
        advance(10)
        replies.add(503 to "{}")
        assertTrue(worker().execute(ExecuteOperationCommand(lost)))
        advance(5)
        failure(lost, 0)
        reply(lost, 1, "succeeded", ""","grantId":"lost"""")
        assertTrue(worker().execute(ExecuteOperationCommand(lost)))
        assertEquals("succeeded", state(lost))
        assertEquals(2, calls.count { it.endsWith("$lost/retry-attempts/1") })
        assertEquals(2, checks())
        val guest = schedule("1205", "guest-notice")
        replies.add(503 to "{}")
        assertTrue(worker().execute(ExecuteOperationCommand(guest)))
        advance(5)
        replies.add(404 to "{}")
        replies.add(503 to "{}")
        assertTrue(worker().execute(ExecuteOperationCommand(guest)))
        assertEquals("unknown", state(guest))
        assertEquals(1, calls.count { it == "PUT guest-notices/$guest" })
        advance(60)
        replies.add(404 to "{}")
        replies.add(200 to """{"items":[],"observedAt":"${clock.instant()}","sourceVersion":1,"nextCursor":null,"snapshotId":"s"}""")
        reply(guest, 0, "succeeded", ""","noticeId":"n"""")
        assertTrue(worker().execute(ExecuteOperationCommand(guest)))
        assertEquals("succeeded", state(guest))
        assertEquals("n", jdbc.queryForObject("SELECT notice_id FROM readiness_check WHERE trigger_kind='final'", String::class.java))
        val interrupted = schedule("aborted")
        requireNotNull(ledger.handoff(interrupted, clock.instant()) { true })
        jdbc.update("UPDATE arrival SET reservation_status='cancelled'")
        advance(5)
        replies.add(404 to "{}")
        assertTrue(worker().execute(ExecuteOperationCommand(interrupted)))
        assertEquals("cancelled", state(interrupted))
        assertEquals(0, calls.count { it == "PUT access-revocations/$interrupted" })
        assertEquals(3, checks())
    }
}
