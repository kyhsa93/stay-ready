package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import stayready.dispatch.application.Command
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.readiness.application.worker.OperationConfirmationWorker
import stayready.shared.cqrs.application.CommandBus
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OperationWebhookTests {
    private val now = Instant.parse("2026-12-16T06:00:00Z")
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() }
    private val client = HttpClient.newHttpClient()

    @AfterEach
    fun close() {
        client.close()
        server.stop(0)
    }

    private fun tables(jdbc: JdbcTemplate) {
        jdbc.execute(java.io.File("../contracts/events/inbox-retry.sql").readText())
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
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10) PRIMARY KEY,time_zone VARCHAR(80))")
        jdbc.update("INSERT INTO property VALUES ('p','Asia/Seoul'),('p1','Asia/Seoul')")
        jdbc.update("UPDATE arrival SET property_id='p1'")
        for (id in listOf("B", "C", "D")) {
            jdbc.update("INSERT INTO arrival VALUES ('p1',?,5,12,8,'confirmed','1205',0)", id)
        }
        proposalTable(jdbc)
        jdbc.execute("ALTER TABLE arrival ADD check_in_date DATE DEFAULT '2026-12-16', ADD check_out_date DATE DEFAULT '2026-12-18'")
        jdbc.execute("CREATE TABLE proposal_approval(proposal_id VARCHAR(128) PRIMARY KEY,approved_by VARCHAR(128),approved_at DATETIME)")
        jdbc.execute(
            "CREATE TABLE change_case(property_id VARCHAR(10),reservation_id VARCHAR(10),change_id VARCHAR(10) PRIMARY KEY," +
                "confirmed_assignment_version BIGINT,stage VARCHAR(30),created_at DATETIME)",
        )
        jdbc.update("INSERT INTO change_case SELECT property_id,reservation_id,reservation_id,8,'preparing-access',NOW() FROM arrival")
        jdbc.update(
            "INSERT INTO room_proposal SELECT change_id,change_id,'1205','1205',11,'2026-12-16','2026-12-18'," +
                "NOW(),'approved',NULL FROM change_case",
        )
        jdbc.update("INSERT INTO proposal_approval SELECT change_id,'operator',NOW() FROM change_case")
        jdbc.update(
            "INSERT INTO operation SELECT CONCAT('pms-',change_id),property_id,reservation_id,change_id,'assignment-change'," +
                "11,change_id,'{}','succeeded',NOW(),NOW(),JSON_OBJECT('reservationVersion',12,'assignmentVersion',8,'roomId','1205') " +
                "FROM change_case",
        )
        server.createContext("/api/v1/properties/p1/grants") { exchange ->
            exchange.use {
                val bytes = """{"snapshotId":"s","sourceVersion":2,"observedAt":"$now","nextCursor":null,"items":[]}""".toByteArray()
                it.sendResponseHeaders(200, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        jdbc.execute(
            "CREATE TABLE event_inbox(producer VARCHAR(30),event_id VARCHAR(128),property_id VARCHAR(10),event_type VARCHAR(60)," +
                "envelope_json JSON,received_at DATETIME(6),PRIMARY KEY(producer,event_id))",
        )
        jdbc.execute(
            "CREATE TABLE subscriber_receipt(subscriber VARCHAR(30),producer VARCHAR(30),event_id VARCHAR(128),processed_at DATETIME(6)," +
                "PRIMARY KEY(subscriber,producer,event_id))",
        )
    }

    @Test
    fun tc46SuccessPrecedesPendingOrLostResponse() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    "--stayready.workflow.enabled=false",
                    "--E2E_CLOCK=$now",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                    """--E2E_URLS={"access":"http://127.0.0.1:${server.address.port}"}""",
                    """--E2E_TOKENS={"worker":"token","access":"secret"}""",
                ).use { context ->
                    val app = context as ServletWebServerApplicationContext
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    tables(jdbc)
                    historyTable(jdbc)
                    for (id in listOf("A", "B", "C", "D")) race(app, jdbc, id)
                    assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM readiness_check", Int::class.java))
                    assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM operation_attempt WHERE status='succeeded'", Int::class.java))
                }
        }
    }

    private fun race(
        app: ServletWebServerApplicationContext,
        jdbc: JdbcTemplate,
        id: String,
    ) {
        val ledger = app.getBean(OperationLedger::class.java)
        val worker = app.getBean(CommandBus::class.java)
        val hooks = app.getBean(OperationConfirmationWorker::class.java)
        val port = requireNotNull(app.webServer).port
        val url = URI.create("http://127.0.0.1:$port/api/v1/webhooks/access")
        val payload =
            """{"reservationId":"$id","assignmentVersion":8,"roomId":"1205",""" +
                """"checkInDate":"2026-12-16","checkOutDate":"2026-12-18"}"""
        val key = requireNotNull(ledger.schedule(Command("p1", id, "access-grant", 8, "1205", payload, id, 5), now))
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.createContext("/api/v1/properties/p1/access-grants/$key") { exchange ->
            exchange.use {
                it.requestBody.readAllBytes()
                held.countDown()
                release.await(8, TimeUnit.SECONDS)
                if (id == "A") {
                    val bytes = """{"id":"$key","lastAttemptNo":0,"status":"pending","updatedAt":"$now"}""".toByteArray()
                    it.sendResponseHeaders(200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
        }

        fun signal(
            event: String,
            version: Int = 1,
            assignment: Int = 8,
            type: String = "AccessGrantPrepared",
        ) {
            val body =
                """
                {"eventId":"$id-$event","eventType":"$type","producer":"access","propertyId":"p1","sourceId":"grant-$id",
                "sourceVersion":$version,"occurredAt":"$now","schemaVersion":1,"data":{
                "reservationId":"$id","assignmentVersion":$assignment,
                "grantId":"grant-$id","roomId":"1205","operationKey":"$key"}}
                """.trimIndent()
            val request =
                HttpRequest
                    .newBuilder(url)
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer secret")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build()
            assertEquals(202, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
        }

        fun status() = jdbc.queryForObject("SELECT status FROM operation WHERE operation_key=?", String::class.java, key)
        val response = CompletableFuture.supplyAsync { worker.execute(ExecuteOperationCommand(key)) }
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            signal("wrong", assignment = 7)
            assertTrue(hooks.runNext())
            assertEquals("in-flight", status())
            if (id == "C") jdbc.update("UPDATE arrival SET reservation_status='cancelled' WHERE reservation_id=?", id)
            if (id == "D") {
                signal("revoked", 2, type = "AccessGrantRevoked")
                assertTrue(hooks.runNext())
                assertEquals("in-flight", status())
            }
            signal("first")
            assertTrue(hooks.runNext())
            assertEquals("succeeded", status())
            signal("first")
            assertFalse(hooks.runNext())
            signal("again")
            assertTrue(hooks.runNext())
        } finally {
            release.countDown()
        }
        assertTrue(response.get(8, TimeUnit.SECONDS))
        assertFalse(worker.execute(ExecuteOperationCommand(key)))
        assertEquals(
            listOf("scheduled", "in-flight", "succeeded"),
            jdbc.queryForList(
                "SELECT result FROM reservation_history WHERE operation_key=? ORDER BY history_id",
                String::class.java,
                key,
            ),
        )
        assertEquals("succeeded", status())
        assertEquals(
            "grant-$id",
            jdbc.queryForObject(
                "SELECT JSON_UNQUOTE(JSON_EXTRACT(result_json,'$.grantId')) FROM operation WHERE operation_key=?",
                String::class.java,
                key,
            ),
        )
    }
}
