package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.worker.AccessPreparationWorker
import stayready.change.application.worker.ChangeNoticeWorker
import stayready.change.application.worker.ProposalRefreshWorker
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.dispatch.application.support.GuestNoticeFactory
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.application.command.CheckTicket
import stayready.readiness.application.command.CheckWork
import stayready.readiness.application.command.toResponseAssessment
import stayready.readiness.application.event.CheckCompletedEvent
import stayready.readiness.application.event.RecoverMissingNoticeEventHandler
import stayready.readiness.application.support.ResponsePolicy
import stayready.readiness.domain.AccessGrant
import stayready.readiness.domain.Observation
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ReadinessPolicy
import stayready.readiness.domain.RoomCondition
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.clock.application.VirtualClock
import stayready.shared.cqrs.application.CommandBus
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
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
                    "--stayready.workflow.enabled=false",
                    "--E2E_CLOCK=$now",
                    """--E2E_URLS={"pms":"$url","housekeeping":"$url","access":"$url","messaging":"$url"}""",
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
    fun u10B02Tc32() =
        fixture { app, jdbc, client, base ->
            assignmentSchema(jdbc)
            val worker = app.getBean(CommandBus::class.java)
            val candidates = app.getBean(ProposalRefreshWorker::class.java)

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

            fun get(
                change: String,
                id: String,
                root: String = base,
            ): HttpResponse<String> {
                val request =
                    HttpRequest
                        .newBuilder(URI.create("$root/$change/proposals/$id/approval"))
                        .header("Authorization", "Bearer a")
                        .GET()
                        .build()
                return client.send(request, HttpResponse.BodyHandlers.ofString())
            }

            assertEquals(404, get("c1", "q1").statusCode())

            fun result(sql: String) = jdbc.queryForObject(sql, String::class.java)
            mode = "ready"
            assertEquals(201, approve("q5", "c2").statusCode())
            jdbc.update("DELETE FROM proposal_approval WHERE proposal_id='q5'")
            assertFalse(worker.execute(ExecuteOperationCommand()))
            assertEquals(0, puts.get())
            val original = approve("q1")
            assertEquals(201, original.statusCode())
            mode = "occupied"
            assertTrue(worker.execute(ExecuteOperationCommand()))
            assertFalse(worker.execute(ExecuteOperationCommand()))
            assertEquals(1, puts.get())
            assertEquals("superseded", result("SELECT status FROM room_proposal WHERE proposal_id='q1'"))
            assertEquals("review", result("SELECT stage FROM change_case WHERE change_id='c1'"))
            val replay = approve("q1")
            assertEquals(200, replay.statusCode())
            assertEquals(original.body(), replay.body())
            val callsBefore = calls.get()
            val approved = get("c1", "q1")
            assertEquals(200, approved.statusCode())
            assertEquals(original.body(), approved.body())
            assertEquals(404, get("c2", "q1").statusCode())
            assertEquals(403, get("c1", "q1", base.replace("/p1/", "/p2/")).statusCode())
            assertEquals(callsBefore, calls.get())
            assertTrue(candidates.runNext())
            assertEquals("no-eligible-room", result("SELECT blocked_reason FROM change_case WHERE change_id='c1'"))
            mode = "replacement"
            assertTrue(candidates.refresh("c1"))
            val newId = requireNotNull(result("SELECT proposal_id FROM room_proposal WHERE room_id='1207' AND status='pending'"))
            assertEquals(201, approve(newId).statusCode())
            assertEquals(original.body(), get("c1", "q1").body())
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM proposal_approval", Int::class.java))
            mode = "assigned"
            assertTrue(worker.execute(ExecuteOperationCommand()))
            assertFalse(worker.execute(ExecuteOperationCommand()))
            assertEquals(2, puts.get())
            assertEquals("8", result("SELECT confirmed_assignment_version FROM change_case WHERE change_id='c1'"))
            assertEquals("pending", result("SELECT status FROM readiness_check WHERE generation=2"))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operation WHERE kind!='assignment-change'", Int::class.java))
        }

    @Test
    fun recoveryAfterProjection() =
        fixture { app, jdbc, client, base ->
            assignmentSchema(jdbc)
            val worker = app.getBean(CommandBus::class.java)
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
                assertTrue(worker.execute(ExecuteOperationCommand(requireNotNull(key))))
                assertFalse(worker.execute(ExecuteOperationCommand(key)))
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

    @ParameterizedTest
    @ValueSource(strings = ["pms", "revocation", "empty"])
    fun b04Tc18Tc26Tc27(first: String) =
        fixture { app, jdbc, client, base ->
            assignmentSchema(jdbc)
            val grants = app.getBean(AccessPreparationWorker::class.java)
            val access = app.getBean(AccessPreparationState::class.java)
            val worker = app.getBean(CommandBus::class.java)
            val clock = app.getBean(VirtualClock::class.java)
            val requests = ConcurrentLinkedQueue<String>()
            val gets = AtomicInteger()
            val unavailableScans = AtomicInteger()
            server.createContext("/api/v1/properties/p1/grants") { exchange ->
                if (mode == "offline") unavailableScans.incrementAndGet()
                exchange.use {
                    val bytes = """{"snapshotId":"s","sourceVersion":5,"observedAt":"$now","nextCursor":null,"items":[]}""".toByteArray()
                    it.sendResponseHeaders(if (mode == "offline") 503 else 200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
            server.createContext("/api/v1/properties/p1/access-grants/") { exchange ->
                exchange.use {
                    val key = it.requestURI.path.substringAfterLast('/')
                    if (it.requestMethod == "PUT") {
                        requests.add(it.requestBody.readAllBytes().decodeToString())
                        it.sendResponseHeaders(503, -1)
                    } else {
                        gets.incrementAndGet()
                        val bytes =
                            (
                                """{"id":"$key","lastAttemptNo":0,"status":"succeeded","grantId":"fresh",""" +
                                    """"updatedAt":"$now"}"""
                            ).toByteArray()
                        it.sendResponseHeaders(200, bytes.size.toLong())
                        it.responseBody.write(bytes)
                    }
                }
            }

            fun count() = jdbc.queryForObject("SELECT COUNT(*) FROM operation WHERE kind='access-grant'", Int::class.java)

            fun state() = jdbc.queryForObject("SELECT stage FROM change_case WHERE change_id='c1'", String::class.java)
            mode = "assigned"
            val request =
                HttpRequest
                    .newBuilder(URI.create("$base/c1/proposals/q1/approval"))
                    .header("Authorization", "Bearer a")
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString("""{"expectedReservationVersion":12}"""))
                    .build()
            assertEquals(201, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
            if (first != "empty") {
                jdbc.update(
                    "INSERT INTO operation VALUES('r','p1','A','c1','access-revocation',7,'old','{}',?,NOW(),NOW(),NULL)",
                    if (first == "pms") "unknown" else "succeeded",
                )
            }
            assertFalse(grants.runNext())
            assertEquals(0, count())
            val pms = jdbc.queryForObject("SELECT operation_key FROM operation WHERE kind='assignment-change'", String::class.java)
            assertTrue(worker.execute(ExecuteOperationCommand(requireNotNull(pms))))
            assertFalse(grants.runNext())
            jdbc.update("UPDATE arrival SET assignment_version=8,reservation_version=13,room_id='1205'")
            if (first == "pms") {
                assertFalse(grants.runNext())
                jdbc.update("UPDATE operation SET status='succeeded' WHERE operation_key='r'")
            }
            for (status in listOf("unknown", "permanent-failure")) {
                jdbc.update("UPDATE operation SET status=? WHERE operation_key=?", status, pms)
                assertFalse(grants.runNext())
                assertEquals(0, count())
            }
            jdbc.update("UPDATE operation SET status='succeeded' WHERE operation_key=?", pms)
            mode = "offline"
            Thread.sleep(300)
            assertFalse(grants.runNext())
            assertTrue(unavailableScans.get() > 0)
            assertEquals("awaiting-confirmations", state())
            assertEquals(0, count())
            mode = "assigned"
            Thread.sleep(300)
            val scans = List(2) { CompletableFuture.supplyAsync { grants.runNext() } }
            assertEquals(1, scans.count { it.get() })
            assertEquals("preparing-access", state())
            assertEquals(1, count())
            mode = "offline"
            assertFalse(worker.execute(ExecuteOperationCommand()))
            assertTrue(requests.isEmpty())
            mode = "assigned"
            jdbc.update("UPDATE arrival SET check_generation=check_generation+1")
            assertFalse(worker.execute(ExecuteOperationCommand()))
            assertTrue(grants.runNext())
            assertTrue(worker.execute(ExecuteOperationCommand()))
            assertFalse(grants.runNext())
            assertTrue(access.prepared().isEmpty())
            clock.advance(Duration.ofSeconds(5))
            assertTrue(worker.execute(ExecuteOperationCommand()))
            assertFalse(worker.execute(ExecuteOperationCommand()))
            assertFalse(grants.runNext())
            assertEquals(1, gets.get())
            val expected =
                """{"reservationId":"A","assignmentVersion":8,"roomId":"1205",""" +
                    """"checkInDate":"2026-12-16","checkOutDate":"2026-12-18"}"""
            assertEquals(JsonMapper().readTree(expected), JsonMapper().readTree(requests.single()))
            assertEquals("fresh", access.prepared().single().grantId)
            assertEquals(1, count())
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operation WHERE kind='guest-notice'", Int::class.java))
            if (first == "empty") {
                jdbc.update("UPDATE arrival SET reservation_status='cancelled'")
                assertTrue(access.prepared().isEmpty())
            } else {
                b05Tc22Tc46(app, jdbc, first == "pms")
            }
        }

    private fun b05Tc22Tc46(
        app: ConfigurableApplicationContext,
        jdbc: JdbcTemplate,
        existing: Boolean,
    ) {
        val dispatch = app.getBean(ChangeNoticeWorker::class.java)
        val worker = app.getBean(CommandBus::class.java)
        val requests = ConcurrentLinkedQueue<String>()
        val path = "/api/v1/properties/p1"
        val page = """{"snapshotId":"s","sourceVersion":1,"observedAt":"$now","nextCursor":null,"items":["""
        server.removeContext("$path/grants")

        fun respond(
            resource: String,
            body: (String) -> String,
        ) {
            server.createContext("$path/$resource") { exchange ->
                exchange.use {
                    if (it.requestMethod == "PUT") requests.add(it.requestBody.readAllBytes().decodeToString())
                    val bytes = body(it.requestURI.path.substringAfterLast('/')).toByteArray()
                    it.sendResponseHeaders(if (it.requestMethod == "PUT") 201 else 200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
        }
        respond("reservations/A") {
            """{"id":"A","status":"confirmed","reservationVersion":13,"requiredRoomGrade":"standard",""" +
                """"assignmentVersion":${if (mode == "stale") 9 else 8},"checkInAt":"2026-12-16T07:00:00Z","checkOutDate":"2026-12-18",""" +
                """"assignments":[{"roomId":"1205","startsOn":"2026-12-16","endsOn":"2026-12-18"}],"overlaps":[],""" +
                """"sourceVersion":13,"observedAt":"$now"}"""
        }
        respond("grants") {
            val grant = if (mode == "different") "other" else "fresh"
            page + """{"grantId":"$grant","roomId":"1205","assignmentVersion":8,"status":"active"}]}"""
        }
        respond("notices") { page + "]}" }
        respond("guest-notices/") { key ->
            """{"id":"$key","lastAttemptNo":0,"status":"succeeded","noticeId":"n-new","updatedAt":"$now"}"""
        }
        mode = "different"
        assertFalse(dispatch.runNext())
        mode = "assigned"
        if (existing) {
            val generation = jdbc.queryForObject("SELECT check_generation FROM arrival", Long::class.java)
            val command = app.getBean(GuestNoticeFactory::class.java).create("p1", "A", 8, "1205", generation = generation)
            checkNotNull(app.getBean(OperationLedger::class.java).schedule(command, Instant.parse(now)))
            assertFalse(worker.execute(ExecuteOperationCommand()))
        }
        val recovery = CompletableFuture.runAsync { recoverMissing(app, jdbc) }
        val scans = List(2) { CompletableFuture.supplyAsync { dispatch.runNext() } }
        recovery.get()
        assertEquals(1, scans.count { it.get() })
        mode = "stale"
        assertFalse(worker.execute(ExecuteOperationCommand()))
        assertTrue(requests.isEmpty())
        mode = "assigned"
        val workers = List(2) { CompletableFuture.supplyAsync { worker.execute(ExecuteOperationCommand()) } }
        assertEquals(1, workers.count { it.get() })
        val expected = """{"reservationId":"A","assignmentVersion":8,"roomId":"1205","noticeKind":"room-change"}"""
        assertEquals(JsonMapper().readTree(expected), JsonMapper().readTree(requests.single()))
        assertEquals(
            1,
            jdbc.queryForObject("SELECT COUNT(*) FROM operation WHERE kind='guest-notice' AND status='succeeded'", Int::class.java),
        )
        assertEquals("n-new", jdbc.queryForObject("SELECT notice_id FROM change_case WHERE stage='rechecking'", String::class.java))
        val final = "SELECT COUNT(*) FROM readiness_check WHERE trigger_kind='final' AND notice_id='n-new' AND assignment_version=8"
        assertEquals(1, jdbc.queryForObject(final, Int::class.java))
        assertFalse(dispatch.runNext())
        assertFalse(worker.execute(ExecuteOperationCommand()))
    }

    private fun recoverMissing(
        app: ConfigurableApplicationContext,
        jdbc: JdbcTemplate,
    ) {
        val at = Instant.parse(now)
        val generation = checkNotNull(jdbc.queryForObject("SELECT check_generation FROM arrival", Long::class.java))
        val ticket = CheckTicket("event", "p1", "A", generation, 13, 8)
        val booking = app.getBean(PmsAdapter::class.java).reservation("p1", "A") as GetReservationResult.Found
        val work = CheckWork(ticket, "event", null, ZoneId.of("Asia/Seoul"), booking.observation.value.checkInAt, true)
        val evidence =
            ReadinessEvidence(
                booking.observation,
                Observation(RoomCondition("1205", true, true, false, null), at),
                Observation(listOf(AccessGrant("fresh", "1205", 8, "active")), at),
                Observation(emptyList(), at),
            )
        val assessment = ReadinessPolicy().assess(evidence, at, work.zone)
        assertEquals("notice-missing", assessment.conditions.getValue("notice").reasonCode)
        val check =
            CheckCompletedEvent(
                work,
                at,
                evidence,
                assessment,
                ResponsePolicy.recommend(assessment.toResponseAssessment(), work.checkInAt, at),
            )
        app.getBean(ArrivalLock::class.java).withArrivalLock("p1", "A") {
            eventBusOf(
                RecoverMissingNoticeEventHandler(
                    app.getBean(OperationLedger::class.java),
                    app.getBean(GuestNoticeFactory::class.java),
                    app.getBean(stayready.readiness.application.command.NoticeState::class.java),
                ),
            ).publish(check)
        }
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
