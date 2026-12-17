package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.mysql.MySQLContainer
import stayready.change.application.command.RevokeGrantsCommandHandler
import stayready.change.application.command.RevokeGrantsResult
import stayready.change.application.guard.RevocationGuard
import stayready.change.application.support.GrantReviewSources
import stayready.change.application.worker.GrantReviewWorker
import stayready.change.infrastructure.JdbcChangeIntake
import stayready.change.infrastructure.JdbcRevocationState
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.dispatch.application.command.ExecuteOperationCommandHandler
import stayready.dispatch.application.command.RecordOperationCommandHandler
import stayready.dispatch.infrastructure.HttpCommandGateway
import stayready.reporting.application.event.OperationTransitionedEventHandler
import stayready.reporting.infrastructure.JdbcReservationHistory
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.clock.application.VirtualClock
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.infrastructure.HttpGrantSource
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

class GrantRevocationTests {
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

    @Test
    fun tc37And43() {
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
                schema(jdbc)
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
        val ledger =
            operationLedger(
                jdbc,
                tx,
                eventBusOf(OperationTransitionedEventHandler(JdbcReservationHistory(jdbc, JdbcArrivalLock(jdbc, tx)))),
            )
        val reviews =
            GrantReviewSources(
                JdbcChangeIntake(jdbc),
                JdbcRevocationState(jdbc),
                HttpGrantSource(client, mapper, GrantPageSize().apply { limit = 1 }),
                clock,
            )
        val revoke =
            GrantReviewWorker(
                reviews,
                commandBusOf(RevokeGrantsCommandHandler(reviews, ledger.bus, JdbcArrivalLock(jdbc, tx), clock, mapper)),
                JdbcArrivalLock(jdbc, tx),
            )
        val worker =
            commandBusOf(
                ExecuteOperationCommandHandler(
                    ledger,
                    HttpCommandGateway(client, mapper),
                    commandBusOf(RecordOperationCommandHandler(ledger, ledger.bus, tx, clock, eventBusOf())),
                    HttpNoticeSource(client, mapper),
                    clock,
                    mapper,
                    listOf(RevocationGuard(reviews, clock, mapper)),
                ),
            )
        val old = """{"grantId":"g","assignmentVersion":7,"roomId":"1203","status":"active"}"""
        val older = """{"grantId":"h","assignmentVersion":6,"roomId":"1202","status":"active"}"""
        val current = """{"grantId":"i","assignmentVersion":8,"roomId":"1205","status":"active"}"""

        fun page(
            item: String = "",
            next: String = "null",
        ) {
            val at = clock.instant()
            replies.add(200 to """{"snapshotId":"s","sourceVersion":1,"observedAt":"$at","items":[$item],"nextCursor":$next}""")
        }

        fun both() {
            page(older, "\"next\"")
            page(old)
        }

        fun outage() {
            for (code in listOf(409, 503)) {
                page(old, "\"next\"")
                replies.add(code to "{}")
            }
        }

        fun dispatch(id: String) {
            val key = jdbc.queryForObject("SELECT operation_key FROM operation WHERE target_ref=?", String::class.java, id)
            val at = clock.instant()
            replies.add(200 to """{"id":"$key","lastAttemptNo":0,"status":"succeeded","updatedAt":"$at","grantId":"$id"}""")
            assertTrue(worker.execute(ExecuteOperationCommand()))
            assertEquals("PUT access-revocations/$key", calls.last())
            assertEquals("succeeded", jdbc.queryForObject("SELECT status FROM operation WHERE operation_key=?", String::class.java, key))
        }

        fun count() = jdbc.queryForObject("SELECT COUNT(*) FROM operation", Int::class.java)
        outage()
        assertEquals(RevokeGrantsResult.UNKNOWN, revoke.review("c"))
        assertEquals(0, count())
        assertEquals(4, calls.size)
        page(old)
        page(old)
        val scans = List(2) { CompletableFuture.supplyAsync { revoke.runNext() } }
        assertEquals(1, scans.count { it.get(10, TimeUnit.SECONDS) })
        assertEquals(1, count())
        outage()
        assertFalse(worker.execute(ExecuteOperationCommand()))
        val key = jdbc.queryForObject("SELECT operation_key FROM operation", String::class.java)
        jdbc.update("UPDATE arrival SET check_generation=6")
        assertFalse(worker.execute(ExecuteOperationCommand()))
        jdbc.update("UPDATE readiness_check SET generation=6")
        page(old)
        assertTrue(revoke.runNext())
        assertEquals(key, jdbc.queryForObject("SELECT operation_key FROM operation", String::class.java))
        both()
        dispatch("g")
        both()
        assertEquals(RevokeGrantsResult.WAITING, revoke.review("c"))
        page()
        assertEquals(RevokeGrantsResult.CLEAR, revoke.review("c") { error("approval required") })
        jdbc.update("UPDATE arrival SET assignment_version=8,room_id='1205'")
        jdbc.update("UPDATE change_case SET stage='awaiting-confirmations',confirmed_assignment_version=8")
        jdbc.update("INSERT INTO room_proposal VALUES('c','1205','approved')")
        outage()
        assertEquals(RevokeGrantsResult.UNKNOWN, revoke.review("c") { error("partial") })
        both()
        assertTrue(revoke.runNext())
        assertEquals(2, count())
        both()
        dispatch("h")
        page(current, "\"next\"")
        page(older.replace("active", "revoked"))
        assertEquals(
            RevokeGrantsResult.ADVANCED,
            revoke.review("c") {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive())
                it.version == 8L
            },
        )
        page(current)
        clock.advance(Duration.ofSeconds(120))
        assertEquals(RevokeGrantsResult.UNKNOWN, revoke.review("c") { error("expired") })
        page()
        assertEquals(RevokeGrantsResult.CLEAR, revoke.review("c"))
        jdbc.update("UPDATE arrival SET reservation_status='cancelled'")
        assertEquals(RevokeGrantsResult.STALE, revoke.review("c"))
        assertTrue(replies.isEmpty())
    }

    private fun schema(jdbc: JdbcTemplate) {
        operationTables(jdbc)
        historyTable(jdbc)
        jdbc.execute(
            "CREATE TABLE change_case(property_id VARCHAR(10),reservation_id VARCHAR(10),change_id VARCHAR(10)," +
                "original_room_id VARCHAR(10),problem_id VARCHAR(10),stage VARCHAR(32),confirmed_assignment_version BIGINT,created_at DATETIME(6))",
        )
        jdbc.execute(
            "CREATE TABLE readiness_problem(property_id VARCHAR(10),reservation_id VARCHAR(10),problem_id VARCHAR(10)," +
                "reason_code VARCHAR(30),closed_at DATETIME(6))",
        )
        jdbc.execute(
            "CREATE TABLE readiness_check(property_id VARCHAR(10),reservation_id VARCHAR(10),check_id VARCHAR(10)," +
                "generation BIGINT,status VARCHAR(20))",
        )
        jdbc.execute(
            "CREATE TABLE condition_observation(check_id VARCHAR(10),condition_kind VARCHAR(20),status VARCHAR(20)," +
                "reason_code VARCHAR(30),last_confirmed_at DATETIME(6))",
        )
        jdbc.execute("CREATE TABLE room_proposal(change_id VARCHAR(10),room_id VARCHAR(10),status VARCHAR(20))")
        jdbc.update("INSERT INTO arrival VALUES('p','A',5,12,7,'confirmed','1203')")
        jdbc.update("INSERT INTO change_case VALUES('p','A','c','1203','problem','review',NULL,?)", clock.instant())
        jdbc.update("INSERT INTO readiness_problem VALUES('p','A','problem','out-of-service',NULL)")
        jdbc.update("INSERT INTO readiness_check VALUES('p','A','check',5,'completed')")
        jdbc.update(
            "INSERT INTO condition_observation VALUES('check','assignment','unmet','out-of-service',?)," +
                "('check','notice','met',NULL,?)",
            clock.instant(),
            clock.instant(),
        )
    }
}
