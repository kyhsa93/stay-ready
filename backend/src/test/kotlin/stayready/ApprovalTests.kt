package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import stayready.change.application.command.RecommendRoomsService
import stayready.dispatch.application.command.ExecuteOperationService
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApprovalTests {
    private val now = "2026-12-16T06:00:00Z"

    @Volatile
    private var mode = "offline"
    private val calls = AtomicInteger()

    @Volatile
    private var afterHandoff: () -> Unit = {}
    private val puts = AtomicInteger()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    calls.incrementAndGet()
                    val resource = it.requestURI.path.substringAfterLast('/')
                    if (it.requestMethod == "PUT") {
                        puts.incrementAndGet()
                        afterHandoff()
                        val request = JsonMapper().readTree(it.requestBody.readAllBytes())
                        val room = request["roomId"].asString()
                        val ok = mode == "assigned"
                        val body =
                            if (ok) {
                                """{"id":"$resource","lastAttemptNo":0,"status":"succeeded","updatedAt":"$now",""" +
                                    """"roomId":"$room","reservationVersion":13,"assignmentVersion":8}"""
                            } else {
                                """{"code":"operation-conflict","message":"occupied"}"""
                            }
                        val bytes = body.toByteArray()
                        it.sendResponseHeaders(if (ok) 201 else 409, bytes.size.toLong())
                        it.responseBody.write(bytes)
                        return@use
                    }
                    val json =
                        when (resource) {
                            "A" -> {
                                """{"id":"A","status":"confirmed","reservationVersion":12,""" +
                                    """"requiredRoomGrade":"standard","assignmentVersion":7,""" +
                                    """"checkInAt":"2026-12-16T07:00:00Z","checkOutDate":"2026-12-18",""" +
                                    """"assignments":[],"overlaps":[],"sourceVersion":1,"observedAt":"$now"}"""
                            }

                            "available-rooms" -> {
                                val rooms =
                                    when (mode) {
                                        "occupied" -> ""
                                        "replacement" -> """{"roomId":"1207","grade":"standard"}"""
                                        else -> """{"roomId":"1205","grade":"standard"},{"roomId":"1206","grade":"standard"}"""
                                    }
                                """{"snapshotId":"s","sourceVersion":1,"observedAt":"$now","nextCursor":null,"items":[$rooms]}"""
                            }

                            "condition" -> {
                                """{"cleaned":true,"inspected":${mode != "withdrawn"},"outOfService":${mode == "fault"},""" +
                                    """"assigneeId":null,"sourceVersion":1,"observedAt":"$now"}"""
                            }

                            else -> {
                                error(resource)
                            }
                        }
                    val bytes = json.toByteArray()
                    it.sendResponseHeaders(if (resource == "condition" && mode == "offline") 503 else 200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
            start()
        }

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun u09X01X02Tc21Tc50() = fixture { _, jdbc, client, base -> exercise(jdbc, client, base) }

    private fun fixture(run: (ConfigurableApplicationContext, JdbcTemplate, HttpClient, String) -> Unit) {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val url = "http://127.0.0.1:${server.address.port}"
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    "--E2E_CLOCK=$now",
                    """--E2E_URLS={"pms":"$url","housekeeping":"$url"}""",
                    """--E2E_TOKENS={"operator":"a","worker":"d"}""",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    schema(jdbc)
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    HttpClient.newHttpClient().use { run(app, jdbc, it, "http://127.0.0.1:$port/api/v1/properties/p1/room-changes") }
                }
        }
    }

    @Test
    fun b02Tc32() =
        fixture { app, jdbc, client, base ->
            assignmentSchema(jdbc)
            val worker = app.getBean(ExecuteOperationService::class.java)
            val candidates = app.getBean(RecommendRoomsService::class.java)

            fun approve(
                id: String,
                change: String = "c1",
            ): HttpResponse<String> {
                val request =
                    HttpRequest
                        .newBuilder(URI.create("$base/$change/proposals/$id/approval"))
                        .header("Authorization", "Bearer a")
                        .header("Content-Type", "application/json")
                        .PUT(HttpRequest.BodyPublishers.ofString("""{"expectedReservationVersion":12}"""))
                        .build()
                return client.send(request, HttpResponse.BodyHandlers.ofString())
            }

            fun result(sql: String) = jdbc.queryForObject(sql, String::class.java)
            mode = "ready"
            assertEquals(201, approve("q5", "c2").statusCode())
            jdbc.update("DELETE FROM proposal_approval WHERE proposal_id='q5'")
            assertFalse(worker.runNext())
            assertEquals(0, puts.get())
            val original = approve("q1")
            assertEquals(201, original.statusCode())
            mode = "occupied"
            assertTrue(worker.runNext())
            assertFalse(worker.runNext())
            assertEquals(1, puts.get())
            assertEquals("superseded", result("SELECT status FROM room_proposal WHERE proposal_id='q1'"))
            assertEquals("review", result("SELECT stage FROM change_case WHERE change_id='c1'"))
            val replay = approve("q1")
            assertEquals(200, replay.statusCode())
            assertEquals(original.body(), replay.body())
            assertTrue(candidates.runNext())
            assertEquals("no-eligible-room", result("SELECT blocked_reason FROM change_case WHERE change_id='c1'"))
            mode = "replacement"
            assertTrue(candidates.refresh("c1"))
            val newId = requireNotNull(result("SELECT proposal_id FROM room_proposal WHERE room_id='1207' AND status='pending'"))
            assertEquals(201, approve(newId).statusCode())
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM proposal_approval", Int::class.java))
            mode = "assigned"
            assertTrue(worker.runNext())
            assertFalse(worker.runNext())
            assertEquals(2, puts.get())
            assertEquals("8", result("SELECT confirmed_assignment_version FROM change_case WHERE change_id='c1'"))
            assertEquals("pending", result("SELECT status FROM readiness_check WHERE generation=2"))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operation WHERE kind!='assignment-change'", Int::class.java))
        }

    @Test
    fun recoveryAfterProjection() =
        fixture { app, jdbc, client, base ->
            assignmentSchema(jdbc)
            val worker = app.getBean(ExecuteOperationService::class.java)
            mode = "assigned"
            for ((change, id) in listOf("c1" to "q1", "c2" to "q5")) {
                val request =
                    HttpRequest
                        .newBuilder(URI.create("$base/$change/proposals/$id/approval"))
                        .header("Authorization", "Bearer a")
                        .header("Content-Type", "application/json")
                        .PUT(HttpRequest.BodyPublishers.ofString("""{"expectedReservationVersion":12}"""))
                        .build()
                assertEquals(201, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
            }

            fun run(id: String) {
                val key = jdbc.queryForObject("SELECT operation_key FROM operation WHERE target_ref=?", String::class.java, id)
                assertTrue(worker.run(requireNotNull(key)))
                assertFalse(worker.run(key))
            }
            afterHandoff = { jdbc.update("UPDATE arrival SET reservation_version=13,assignment_version=8,room_id='1205'") }
            run("q1")
            assertEquals(
                8L,
                jdbc.queryForObject("SELECT confirmed_assignment_version FROM change_case WHERE change_id='c1'", Long::class.java),
            )
            jdbc.update("UPDATE arrival SET reservation_version=12,assignment_version=7,room_id='1203'")
            afterHandoff = { jdbc.update("UPDATE arrival SET reservation_version=14,assignment_version=9,room_id='1208'") }
            run("q5")
            val reason = jdbc.queryForObject("SELECT blocked_reason FROM change_case WHERE change_id='c2'", String::class.java)
            assertEquals("assignment-superseded", reason)
            assertEquals(2, puts.get())
        }

    private fun assignmentSchema(jdbc: JdbcTemplate) {
        jdbc.execute("ALTER TABLE arrival ADD row_version BIGINT DEFAULT 0")
        jdbc.execute(
            "CREATE TABLE readiness_check(check_id VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "generation BIGINT,trigger_kind VARCHAR(20),request_key VARCHAR(128),assignment_version BIGINT," +
                "notice_id VARCHAR(128),requested_at DATETIME(6),status VARCHAR(20))",
        )
        jdbc.execute(
            "CREATE TABLE readiness_problem(property_id VARCHAR(10),reservation_id VARCHAR(10),problem_id VARCHAR(10)," +
                "reason_code VARCHAR(30),closed_at DATETIME(6))",
        )
        jdbc.execute(
            "CREATE TABLE condition_observation(check_id VARCHAR(10),condition_kind VARCHAR(20),status VARCHAR(20)," +
                "reason_code VARCHAR(30),last_confirmed_at DATETIME(6))",
        )
        jdbc.update("INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,status) VALUES('r','p1','A',1,'completed')")
        jdbc.update("INSERT INTO readiness_problem VALUES('p1','A','c1','fault',NULL)")
        jdbc.update("INSERT INTO condition_observation VALUES('r','assignment','unmet','out-of-service',?)", Instant.parse(now))
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        client: HttpClient,
        base: String,
    ) {
        fun approve(
            id: String,
            change: String = "c1",
            version: Int = 12,
        ): HttpResponse<String> {
            val body = HttpRequest.BodyPublishers.ofString("""{"expectedReservationVersion":$version}""")
            val request =
                HttpRequest
                    .newBuilder(URI.create("$base/$change/proposals/$id/approval"))
                    .header("Authorization", "Bearer a")
                    .header("Content-Type", "application/json")
                    .PUT(body)
                    .build()
            return client.send(request, HttpResponse.BodyHandlers.ofString())
        }

        fun count(table: String) = jdbc.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java)
        assertEquals(404, approve("q1", "c2").statusCode())
        assertEquals(409, approve("q1", version = 13).statusCode())
        assertEquals(0, calls.get())
        for ((q, reason) in listOf("q3" to "withdrawn", "q4" to "fault")) {
            mode = "offline"
            assertEquals(503, approve(q).statusCode())
            assertEquals("pending", jdbc.queryForObject("SELECT status FROM room_proposal WHERE proposal_id=?", String::class.java, q))
            mode = reason
            assertEquals(409, approve(q).statusCode())
            assertEquals("invalidated", jdbc.queryForObject("SELECT status FROM room_proposal WHERE proposal_id=?", String::class.java, q))
        }
        mode = "offline"
        assertEquals(503, approve("q1").statusCode())
        mode = "ready"
        jdbc.execute("ALTER TABLE operation ADD CONSTRAINT fail_command CHECK (kind!='assignment-change')")
        assertEquals(500, approve("q1").statusCode())
        jdbc.execute("ALTER TABLE operation DROP CHECK fail_command")
        assertEquals(0, count("operation"))
        assertEquals(0, count("proposal_approval"))
        assertEquals("review", jdbc.queryForObject("SELECT stage FROM change_case WHERE change_id='c1'", String::class.java))
        val results = listOf("q1", "q2").map { CompletableFuture.supplyAsync { approve(it) } }.map { it.get() }
        assertEquals(listOf(201, 409), results.map { it.statusCode() }.sorted())
        assertTrue(results.single { it.statusCode() == 409 }.body().contains("approval-conflict"))
        val winner = results.single { it.statusCode() == 201 }
        val id = JsonMapper().readTree(winner.body())["proposalId"].asString()
        val before = calls.get()
        mode = "offline"
        val replay = approve(id)
        assertEquals(200, replay.statusCode())
        assertEquals(winner.body(), replay.body())
        assertEquals(winner.headers().firstValue("Location"), replay.headers().firstValue("Location"))
        assertEquals(before, calls.get())
        assertEquals(id, jdbc.queryForObject("SELECT target_ref FROM operation", String::class.java))
        assertEquals("operator", jdbc.queryForObject("SELECT approved_by FROM proposal_approval", String::class.java))
        mode = "ready"
        val same = List(2) { CompletableFuture.supplyAsync { approve("q5", "c2") } }.map { it.get() }
        assertEquals(listOf(200, 201), same.map { it.statusCode() }.sorted())
        assertEquals(same.first().body(), same.last().body())
        assertEquals(2, count("operation"))
        assertEquals(2, count("proposal_approval"))
    }

    private fun schema(jdbc: JdbcTemplate) {
        operationTables(jdbc)
        proposalTable(jdbc)
        historyTable(jdbc)
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10),time_zone VARCHAR(50))")
        jdbc.update("INSERT INTO property VALUES('p1','Asia/Seoul')")
        jdbc.execute(
            "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),reservation_version BIGINT," +
                "assignment_version BIGINT,room_id VARCHAR(10),required_room_grade VARCHAR(20),check_in_date DATE,check_out_date DATE," +
                "reservation_status VARCHAR(20),check_generation BIGINT,PRIMARY KEY(property_id,reservation_id))",
        )
        jdbc.update("INSERT INTO arrival VALUES('p1','A',12,7,'1203','standard','2026-12-16','2026-12-18','confirmed',1)")
        jdbc.execute(
            "CREATE TABLE change_case(change_id VARCHAR(10) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "problem_id VARCHAR(10),original_room_id VARCHAR(10),stage VARCHAR(30),blocked_reason VARCHAR(128)," +
                "confirmed_assignment_version BIGINT, notice_id VARCHAR(10),last_applied_generation BIGINT,row_version BIGINT," +
                "created_at DATETIME(6),updated_at DATETIME(6))",
        )
        jdbc
            .execute(
                "CREATE TABLE proposal_approval(proposal_id VARCHAR(128) PRIMARY KEY,approved_by VARCHAR(128),approved_at DATETIME(6))",
            )
        for (id in listOf("c1", "c2")) {
            jdbc.update("INSERT INTO change_case VALUES(?,'p1','A',?,'1203','review',NULL,NULL,NULL,0,0,NOW(),NOW())", id, id)
        }
        for (i in 1..5) {
            val room = if (i == 2) "1206" else "1205"
            jdbc.update(
                "INSERT INTO room_proposal VALUES(?,?,?,?,12,'2026-12-16','2026-12-18',NOW(),'pending',NULL)",
                "q$i",
                if (i == 5) "c2" else "c1",
                room,
                room,
            )
        }
    }
}
