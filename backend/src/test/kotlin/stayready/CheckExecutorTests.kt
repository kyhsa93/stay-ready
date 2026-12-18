package stayready

import com.sun.management.ThreadMXBean
import com.sun.net.httpserver.HttpServer
import jakarta.persistence.OptimisticLockException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.mysql.MySQLContainer
import stayready.change.application.command.ApplyFinalCheckCommandHandler
import stayready.change.application.command.CreateRoomChangeCommandHandler
import stayready.change.application.command.PublishProposalsCommandHandler
import stayready.change.application.event.AssignmentProblemEventHandler
import stayready.change.application.event.ReadinessCheckCompletedEventHandler
import stayready.change.application.support.CandidateEvidenceCollector
import stayready.change.application.worker.AssignmentProblemWorker
import stayready.change.application.worker.FinalCheckWorker
import stayready.change.application.worker.ProposalRefreshWorker
import stayready.change.domain.ChangeStage
import stayready.change.domain.RoomChangeRepository
import stayready.change.infrastructure.AvailabilityAdapterImpl
import stayready.change.infrastructure.JdbcChangeIntake
import stayready.change.infrastructure.JdbcFinalCheckState
import stayready.change.infrastructure.JdbcProposalState
import stayready.change.infrastructure.persistence.RoomChangeRepositoryImpl
import stayready.delivery.application.Envelope
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.dispatch.application.Outcome
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.dispatch.application.command.ExecuteOperationCommandHandler
import stayready.dispatch.application.command.RecordOperationCommandHandler
import stayready.dispatch.application.support.GuestNoticeFactory
import stayready.dispatch.infrastructure.HttpCommandGateway
import stayready.readiness.application.command.CheckControl
import stayready.readiness.application.command.CheckQueue
import stayready.readiness.application.command.ExecuteBatchCommandHandler
import stayready.readiness.application.command.ExecuteCheckCommand
import stayready.readiness.application.command.ExecuteCheckCommandHandler
import stayready.readiness.application.command.RegisterBatchArrivalCommandHandler
import stayready.readiness.application.command.ScheduleBatchCommandHandler
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.event.CheckCompletedEvent
import stayready.readiness.application.event.IdentifyAssignmentProblemsEventHandler
import stayready.readiness.application.event.PublishFinalCheckEventHandler
import stayready.readiness.application.event.RecoverMissingNoticeEventHandler
import stayready.readiness.application.event.ScheduleHousekeepingAlertEventHandler
import stayready.readiness.application.event.ScheduleRecheckEventHandler
import stayready.readiness.application.guard.HousekeepingAlertGuard
import stayready.readiness.application.guard.StandaloneNoticeGuard
import stayready.readiness.application.support.GuestNoticeVerifier
import stayready.readiness.application.worker.BatchWorker
import stayready.readiness.infrastructure.JdbcArrivalDetails
import stayready.readiness.infrastructure.JdbcAssignmentProblems
import stayready.readiness.infrastructure.JdbcBatchQueue
import stayready.readiness.infrastructure.JdbcCheckQueue
import stayready.readiness.infrastructure.JdbcHousekeepingDelays
import stayready.readiness.infrastructure.JdbcNoticeState
import stayready.readiness.infrastructure.PmsAdapterImpl
import stayready.readiness.infrastructure.VirtualCheckTasks
import stayready.readiness.infrastructure.persistence.BatchArrivalRepositoryImpl
import stayready.readiness.infrastructure.persistence.BatchRepositoryImpl
import stayready.reporting.application.event.CheckConcludedEventHandler
import stayready.reporting.application.event.OperationTransitionedEventHandler
import stayready.reporting.application.event.RoomChangeSavedEventHandler
import stayready.reporting.infrastructure.JdbcReservationHistory
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.clock.application.VirtualClock
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.application.GrantSource
import stayready.shared.integration.application.HousekeepingSource
import stayready.shared.integration.infrastructure.HttpGrantSource
import stayready.shared.integration.infrastructure.HttpHousekeepingSource
import stayready.shared.integration.infrastructure.HttpNoticeSource
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckExecutorTests {
    private lateinit var changes: RoomChangeRepository
    private val start = Instant.parse("2026-12-16T06:30:00Z")
    private val clock = VirtualClock(start)
    private val base = "/api/v1/properties/p/"
    private val room = "rooms/101/condition"
    private val booking = "reservations/A"
    private val grants = "grants?reservationId=A&limit=50"
    private val notices = "notices?reservationId=A&assignmentVersion=2"
    private val submissions = CopyOnWriteArrayList<String>()
    private val replies = ConcurrentHashMap<String, String>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext(base) { exchange ->
                exchange.use {
                    if (it.requestMethod == "PUT") submissions.add(it.requestBody.readAllBytes().decodeToString())
                    val body = replies[it.requestURI.toString().removePrefix(base)]
                    val bytes = (body ?: "{}").toByteArray()
                    it.sendResponseHeaders(if (body == null) 503 else 200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
            start()
        }

    private val tasks = VirtualCheckTasks()

    @AfterEach
    fun close() {
        tasks.close()
        server.stop(0)
    }

    private fun sources() {
        val at = clock.instant()
        val meta = """"observedAt":"$at","sourceVersion":4"""
        replies[booking] =
            """{$meta,"id":"A","status":"confirmed","reservationVersion":1,"assignmentVersion":2,"requiredRoomGrade":"G",""" +
            """"checkInAt":"2026-12-16T07:00:00Z","checkOutDate":"2026-12-18","overlaps":[],""" +
            """"assignments":[{"roomId":"101","startsOn":"2026-12-16","endsOn":"2026-12-18"}]}"""
        replies[room] = """{$meta,"inspected":true,"cleaned":true,"outOfService":false,"assigneeId":null}"""
        val page = """{$meta,"snapshotId":"s","nextCursor":null,"items":["""
        replies[grants] = page + """{"roomId":"101","grantId":"g","assignmentVersion":2,"status":"active"}]}"""
        replies[notices] = page + """{"roomId":"101","operationKey":"k","status":"succeeded","noticeId":"n","dispatchedAt":"$at"}]}"""
    }

    private fun schema(jdbc: JdbcTemplate) {
        jdbc.execute(
            "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_generation BIGINT," +
                "reservation_version BIGINT,assignment_version BIGINT,reservation_status VARCHAR(20)," +
                "readiness VARCHAR(20),priority VARCHAR(20),last_checked_at DATETIME(6),row_version BIGINT," +
                "PRIMARY KEY(property_id,reservation_id))",
        )
        jdbc.execute(
            "CREATE TABLE readiness_check(check_id VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "generation BIGINT,trigger_kind VARCHAR(20),request_key VARCHAR(128),assignment_version BIGINT," +
                "notice_id VARCHAR(128),requested_at DATETIME(6),finished_at DATETIME(6),status VARCHAR(20),verdict VARCHAR(20)," +
                "error_code VARCHAR(128),superseded_by VARCHAR(128),UNIQUE(property_id,reservation_id,generation))",
        )
        jdbc.update("INSERT INTO arrival VALUES ('p','A',0,1,2,'confirmed','ready','normal',NULL,0)")
        jdbc.execute("CREATE TABLE property (property_id VARCHAR(10),time_zone VARCHAR(40))")
        jdbc.update("INSERT INTO property VALUES ('p','Asia/Seoul')")
        jdbc.execute(
            "ALTER TABLE arrival ADD room_id VARCHAR(10),ADD check_in_at DATETIME(6),ADD check_in_date DATE," +
                "ADD check_out_date DATE,ADD required_room_grade VARCHAR(20)",
        )
        jdbc.update("UPDATE arrival SET room_id='101',check_in_at='2026-12-16 07:00:00',check_in_date='2026-12-16'")
        jdbc.execute(
            "CREATE TABLE condition_observation(check_id VARCHAR(128),condition_kind VARCHAR(30),status VARCHAR(20)," +
                "reason_code VARCHAR(64),source_id VARCHAR(128),source_version BIGINT,observed_at DATETIME(6)," +
                "last_confirmed_at DATETIME(6),evidence_json JSON,PRIMARY KEY(check_id,condition_kind))",
        )
        jdbc.execute(
            "CREATE TABLE change_case(property_id VARCHAR(10),reservation_id VARCHAR(10),stage VARCHAR(30)," +
                "change_id VARCHAR(128),created_at DATETIME(6),blocked_reason VARCHAR(64)," +
                "confirmed_assignment_version BIGINT,notice_id VARCHAR(128))",
        )
    }

    @Test
    fun rechecksUsingLiveSourcesAndCommitsOnlyLatestResults() = withSources(::exercise)

    @Test
    fun workersSharePagesAndRevisitPendingHeadAfterSweep() =
        withSources { jdbc, _, _ ->
            val queue = JdbcCheckQueue(jdbc)
            assertEquals(null, queue.pending())
            jdbc.update(
                "INSERT INTO readiness_check(check_id,trigger_kind,requested_at,status) " +
                    "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<205) " +
                    "SELECT LPAD(n,3,'0'),'manual','2026-12-16 12:00:00.000123','pending' FROM ids",
            )
            val expected = (1..205).map { it.toString().padStart(3, '0') }
            assertEquals(expected.take(100), List(100) { queue.pending() })
            jdbc.update("UPDATE readiness_check SET status='completed' WHERE check_id='100'")
            val remaining =
                (1..105)
                    .toList()
                    .parallelStream()
                    .map { queue.pending() }
                    .toList()
            assertEquals(expected.drop(100).toSet(), remaining.toSet())
            assertEquals("001", queue.pending())
        }

    @Test
    fun continuousAppendsCannotDelayHeadBeyondInitialSweep() =
        withSources { jdbc, _, _ ->
            val queue = JdbcCheckQueue(jdbc)

            fun append(offset: Int) {
                jdbc.update(
                    "INSERT INTO readiness_check(check_id,trigger_kind,requested_at,status) " +
                        "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<100) " +
                        "SELECT LPAD(n+?,3,'0'),'manual','2026-12-16 12:00:00.000123','pending' FROM ids",
                    offset,
                )
            }
            append(0)
            append(100)
            repeat(2) { page ->
                repeat(100) { assertEquals((page * 100 + it + 1).toString().padStart(3, '0'), queue.pending()) }
                append(200 + page * 100)
            }
            assertEquals("001", queue.pending())
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_CHECK_SCALE", matches = "1")
    fun measureQueue() =
        withSources { jdbc, tx, client ->
            val memory =
                java.lang.management.ManagementFactory
                    .getThreadMXBean() as ThreadMXBean
            memory.isThreadAllocatedMemoryEnabled = true
            val mapper = JsonMapper()
            val store = ReadinessFixture(jdbc, tx, eventBusOf())
            jdbc.update("UPDATE arrival SET check_generation=100001")

            fun sample(
                size: Int,
                legacy: Boolean,
            ) {
                val queue = JdbcCheckQueue(jdbc)
                val all =
                    object : CheckQueue by queue {
                        override fun pending() =
                            jdbc
                                .queryForList(
                                    "SELECT check_id FROM readiness_check WHERE status='pending' AND trigger_kind <> 'scheduled' " +
                                        "ORDER BY requested_at,check_id",
                                    String::class.java,
                                ).firstOrNull()
                    }
                val handler =
                    ExecuteCheckCommandHandler(
                        tasks,
                        if (legacy) all else queue,
                        store.finishBus,
                        tx,
                        JdbcArrivalLock(jdbc, tx),
                        clock,
                        PmsAdapterImpl(client, mapper),
                        HttpHousekeepingSource(client, mapper),
                        HttpGrantSource(client, mapper, GrantPageSize()),
                        HttpNoticeSource(client, mapper),
                        eventBusOf(),
                    )
                val bytes = memory.currentThreadAllocatedBytes
                val start = System.nanoTime()
                val ran = handler.execute(ExecuteCheckCommand())
                val micros = (System.nanoTime() - start) / 1000
                val allocated = memory.currentThreadAllocatedBytes - bytes
                assertEquals(size > 0, ran)
                if (ran) {
                    assertEquals(
                        1,
                        jdbc.update(
                            "UPDATE readiness_check SET status='pending',finished_at=NULL,superseded_by=NULL " +
                                "WHERE generation=1 AND status='superseded'",
                        ),
                    )
                }
                println("size=$size legacy=$legacy micros=$micros bytes=$allocated")
            }

            for (size in listOf(0, 1000, 100000)) {
                jdbc.update("DELETE FROM readiness_check")
                if (size > 0) {
                    jdbc.update(
                        "INSERT INTO readiness_check(check_id,property_id,reservation_id,generation,trigger_kind,requested_at,status) " +
                            "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<?) " +
                            "SELECT /*+ SET_VAR(cte_max_recursion_depth=100001) */ LPAD(n,6,'0'),'p','A',n,'event'," +
                            "'2026-12-16 12:00:00','pending' FROM ids",
                        size,
                    )
                }
                repeat(4) {
                    sample(size, it % 2 == 0)
                    sample(size, it % 2 != 0)
                }
            }
        }

    private fun withSources(exercise: (JdbcTemplate, Transactions, HttpServiceClient) -> Unit) {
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
                context
                    .register(
                        MySqlConfiguration::class.java,
                        JdbcArrivalLock::class.java,
                        RoomChangeRepositoryImpl::class.java,
                        JdbcReservationHistory::class.java,
                        RoomChangeSavedEventHandler::class.java,
                        stayready.shared.cqrs.infrastructure.BusConfiguration::class.java,
                    )
                context.refresh()
                changes = context.getBean(RoomChangeRepository::class.java)
                val jdbc = context.getBean(JdbcTemplate::class.java)
                val tx = context.getBean(Transactions::class.java)
                schema(jdbc)
                val url = "http://127.0.0.1:${server.address.port}"
                val urls = """{"pms":"$url","housekeeping":"$url","access":"$url","messaging":"$url"}"""
                val env = MockEnvironment().withProperty("E2E_URLS", urls).withProperty("E2E_TOKENS", """{"worker":"token"}""")
                HttpServiceClient(env, JsonMapper()).use { client -> exercise(jdbc, tx, client) }
            }
        }
    }

    @Test
    fun tc07Tc34HousekeepingDelayEpisodesAndPrioritySteps() =
        withSources { jdbc, tx, client ->
            changeTables(jdbc)
            operationTables(jdbc)
            val mapper = JsonMapper()
            val ledger = operationLedger(jdbc, tx, eventBusOf())
            val delays = JdbcHousekeepingDelays(jdbc)
            val store = ReadinessFixture(jdbc, tx, eventBusOf())
            val housekeeping = HttpHousekeepingSource(client, mapper)
            val messages = HttpNoticeSource(client, mapper)
            val checks =
                commandBusOf(
                    ExecuteCheckCommandHandler(
                        tasks,
                        JdbcCheckQueue(jdbc),
                        store.finishBus,
                        tx,
                        JdbcArrivalLock(jdbc, tx),
                        clock,
                        PmsAdapterImpl(client, mapper),
                        housekeeping,
                        HttpGrantSource(client, mapper, GrantPageSize()),
                        messages,
                        eventBusOf(
                            ScheduleHousekeepingAlertEventHandler(
                                delays,
                                ledger,
                                JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf()),
                                mapper,
                                store.housekeeping,
                            ),
                        ),
                    ),
                )
            val dispatch =
                commandBusOf(
                    ExecuteOperationCommandHandler(
                        ledger,
                        HttpCommandGateway(client, mapper),
                        commandBusOf(RecordOperationCommandHandler(ledger, ledger.bus, tx, clock, eventBusOf())),
                        messages,
                        clock,
                        mapper,
                        listOf(HousekeepingAlertGuard(delays, housekeeping, mapper, clock)),
                    ),
                )

            fun checkRoom(
                seconds: Long,
                assigned: Boolean = true,
                clean: Boolean = false,
            ) {
                clock.set(start.plusSeconds(seconds))
                sources()
                if (assigned) replies[room] = replies.getValue(room).replace("null", "\"staff\"")
                if (!clean) replies[room] = replies.getValue(room).replace("\"cleaned\":true", "\"cleaned\":false")
                val ticket = (store.start(StartCheckCommand("p", "A", "event"), clock.instant()) as StartCheckResult.Started).ticket
                assertTrue(checks.execute(ExecuteCheckCommand(ticket.id)))
            }

            fun count(table: String) = jdbc.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java)

            fun problem() =
                requireNotNull(jdbc.queryForObject("SELECT problem_id FROM readiness_problem WHERE closed_at IS NULL", String::class.java))

            fun send(
                priority: String,
                id: String,
            ) {
                val key =
                    requireNotNull(
                        jdbc.queryForObject("SELECT operation_key FROM operation WHERE target_ref=?", String::class.java, "$id:$priority"),
                    )
                replies["housekeeping-alerts/$key"] =
                    """{"id":"$key","lastAttemptNo":0,"status":"succeeded","updatedAt":"${clock.instant()}"}"""
                assertTrue(dispatch.execute(ExecuteOperationCommand(key)))
                assertFalse(dispatch.execute(ExecuteOperationCommand(key)))
                val body = mapper.readTree(submissions.last())
                assertEquals("A", body["reservationId"].asString())
                assertEquals("101", body["roomId"].asString())
                assertEquals(priority, body["priority"].asString())
                assertEquals(id, body["problemId"].asString())
            }
            checkRoom(-5400)
            assertEquals(0, count("operation"))
            val id = problem()
            checkRoom(-5399, false)
            val detail = JdbcArrivalDetails(jdbc, tx, clock).find("p", "A").result()
            assertTrue(detail.reasonCodes.containsAll(listOf("cleaning-incomplete", "assignee-missing")))
            assertEquals("정비 담당자 지정 후 완료 요청", detail.recommendedAction)
            assertEquals(0, count("operation"))
            checkRoom(-5398)
            checkRoom(-1)
            assertEquals(id, problem())
            send("watch", id)
            checkRoom(0)
            checkRoom(1)
            send("urgent", id)
            checkRoom(2)
            assertEquals(2, count("operation"))
            assertEquals(2, count("event_outbox"))
            checkRoom(3, clean = true)
            assertEquals(0, count("readiness_problem WHERE closed_at IS NULL"))
            checkRoom(4)
            val newId = problem()
            assertTrue(id != newId)
            send("urgent", newId)
            checkRoom(5)
            assertEquals(3, count("operation WHERE status='succeeded'"))
            assertEquals(3, count("event_outbox WHERE event_type='HousekeepingAlertBecameDue'"))
            assertEquals(3, submissions.size)
        }

    @Test
    fun tc22OnlyMissingCurrentNoticeIsDispatchedOnce() =
        withSources { jdbc, tx, client ->
            operationTables(jdbc)
            historyTable(jdbc)
            val mapper = JsonMapper()
            val history = JdbcReservationHistory(jdbc, JdbcArrivalLock(jdbc, tx))
            val ledger =
                operationLedger(jdbc, tx, eventBusOf(OperationTransitionedEventHandler(history)))
            val store = ReadinessFixture(jdbc, tx, eventBusOf(CheckConcludedEventHandler(history)))
            val pms = PmsAdapterImpl(client, mapper)
            val housekeeping = HttpHousekeepingSource(client, mapper)
            val grantsSource = HttpGrantSource(client, mapper, GrantPageSize())
            val messages = HttpNoticeSource(client, mapper)
            val commands = GuestNoticeFactory(mapper)
            val state = JdbcNoticeState(jdbc)
            val verifier = GuestNoticeVerifier(state, clock, pms, housekeeping, grantsSource, messages)
            val recovery = RecoverMissingNoticeEventHandler(ledger, commands, state)
            val executor =
                commandBusOf(
                    ExecuteCheckCommandHandler(
                        tasks,
                        JdbcCheckQueue(jdbc),
                        store.finishBus,
                        tx,
                        JdbcArrivalLock(jdbc, tx),
                        clock,
                        pms,
                        housekeeping,
                        object : GrantSource {
                            override fun grants(
                                propertyId: String,
                                reservationId: String,
                                assignmentVersion: Long?,
                            ) = grantsSource.grants(propertyId, reservationId, assignmentVersion).also {
                                assertTrue(Thread.currentThread().isVirtual)
                                assertTrue(Thread.currentThread().name.startsWith("stayready-check-"))
                            }
                        },
                        messages,
                        eventBusOf(
                            recovery,
                        ),
                    ),
                )
            val results =
                commandBusOf(
                    RecordOperationCommandHandler(
                        ledger,
                        ledger.bus,
                        tx,
                        clock,
                        eventBusOf(ScheduleRecheckEventHandler(store.starter(clock), mapper)),
                    ),
                )
            val dispatch =
                commandBusOf(
                    ExecuteOperationCommandHandler(
                        ledger,
                        HttpCommandGateway(client, mapper),
                        results,
                        messages,
                        clock,
                        mapper,
                        listOf(StandaloneNoticeGuard(state, verifier)),
                    ),
                )

            fun check(trigger: String = "event") {
                val ticket = (store.start(StartCheckCommand("p", "A", trigger), clock.instant()) as StartCheckResult.Started).ticket
                assertTrue(executor.execute(ExecuteCheckCommand(ticket.id)))
            }

            fun changing() = jdbc.update("INSERT INTO change_case VALUES('p','A','preparing-access','c',NOW(),NULL,NULL,NULL)")
            jdbc.update("UPDATE arrival SET assignment_version=1,room_id='100'")
            val previous = requireNotNull(ledger.schedule(commands.create("p", "A", 1, "100"), start))
            requireNotNull(ledger.handoff(previous, start) { true })
            assertTrue(ledger.record(previous, 0, Outcome("succeeded"), start))
            sources()
            check()
            val page = replies.getValue(notices).substringBefore("[") + "["
            replies.remove(notices)
            check()
            replies[notices] = page + """{"roomId":"101","operationKey":"k","status":"pending"}]}"""
            check()
            replies[notices] = page + """{"roomId":"101","operationKey":"k","status":"failed","retryable":true}]}"""
            check()
            replies[notices] = page + "]}"
            replies[grants] = replies.getValue(grants).replace("active", "revoked")
            check()
            sources()
            replies[notices] = page + "]}"
            changing()
            check()
            assertTrue(ledger.candidates().isEmpty())
            jdbc.update("DELETE FROM change_case")
            check()
            val key = ledger.candidates().single()
            changing()
            assertFalse(dispatch.execute(ExecuteOperationCommand(key)))
            jdbc.update("DELETE FROM change_case")
            val checks = listOf("scheduled", "event").map { CompletableFuture.runAsync { check(it) } }
            checks.forEach { it.get(10, TimeUnit.SECONDS) }
            assertFalse(ledger.record(previous, 0, Outcome("succeeded"), start))
            assertEquals(key, ledger.candidates().single())
            assertEquals(key, ledger.schedule(commands.create("p", "A", 2, "101", changeId = "c"), start))
            sources()
            assertFalse(dispatch.execute(ExecuteOperationCommand(key)))
            replies[notices] = page + "]}"
            replies[booking] = replies.getValue(booking).replace("confirmed", "cancelled")
            assertFalse(dispatch.execute(ExecuteOperationCommand(key)))
            sources()
            replies[notices] = page + "]}"
            replies[booking] = replies.getValue(booking).replace("\"reservationVersion\":1", "\"reservationVersion\":2")
            assertFalse(dispatch.execute(ExecuteOperationCommand(key)))
            assertTrue(submissions.isEmpty())
            sources()
            replies[notices] = page + "]}"
            replies["guest-notices/$key"] = """{"id":"$key","lastAttemptNo":0,"status":"succeeded","updatedAt":"$start","noticeId":"n"}"""
            assertTrue(dispatch.execute(ExecuteOperationCommand(key)))
            assertFalse(dispatch.execute(ExecuteOperationCommand(key)))
            sources()
            replies[notices] = replies.getValue(notices).replace("\"k\"", "\"$key\"")
            assertTrue(executor.execute(ExecuteCheckCommand()))
            assertEquals("ready", jdbc.queryForObject("SELECT readiness FROM arrival", String::class.java))
            val payload = mapper.readTree(submissions.single())
            assertEquals("room-change", payload.path("noticeKind").asString())
            assertEquals(2, payload.path("assignmentVersion").asInt())
            assertEquals("101", payload.path("roomId").asString())
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT COUNT(*) FROM reservation_history WHERE operation_key=? AND result='succeeded'",
                    Int::class.java,
                    key,
                ),
            )
        }

    @Test
    fun tc16And20StartOneReviewForEachConfirmedAssignmentProblem() =
        withSources { jdbc, tx, client ->
            changeTables(jdbc)
            val mapper = JsonMapper()
            val events = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
            val store = ReadinessFixture(jdbc, tx, eventBusOf())
            val queries = JdbcChangeIntake(jdbc)
            val create = commandBusOf(CreateRoomChangeCommandHandler(queries, changes, JdbcArrivalLock(jdbc, tx), clock))
            val intake = AssignmentProblemWorker(events, mapper, eventBusOf(AssignmentProblemEventHandler(create)), clock)
            val executor =
                commandBusOf(
                    ExecuteCheckCommandHandler(
                        tasks,
                        JdbcCheckQueue(jdbc),
                        store.finishBus,
                        tx,
                        JdbcArrivalLock(jdbc, tx),
                        clock,
                        PmsAdapterImpl(client, mapper),
                        HttpHousekeepingSource(client, mapper),
                        HttpGrantSource(client, mapper, GrantPageSize()),
                        HttpNoticeSource(client, mapper),
                        eventBusOf(IdentifyAssignmentProblemsEventHandler(JdbcAssignmentProblems(jdbc), events, mapper, store.assignment)),
                    ),
                )

            fun check() {
                val ticket = (store.start(StartCheckCommand("p", "A", "event"), clock.instant()) as StartCheckResult.Started).ticket
                assertTrue(executor.execute(ExecuteCheckCommand(ticket.id)))
            }

            fun count(table: String) = jdbc.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java)

            fun consume() {
                assertTrue(events.relayNext(clock.instant()))
                assertFalse(events.relayNext(clock.instant()))
                assertTrue(intake.runNext())
                assertFalse(intake.runNext())
            }
            receiver(jdbc, tx).receive(Envelope("pms", "reserved", "p", "ReservationChanged", "{}"), start)
            sources()
            val original = replies.getValue(booking)
            val overlap = """[{"roomId":"101","startsOn":"2026-12-17","endsOn":"2026-12-18"}]"""
            replies[booking] = original.replace("[]", overlap)
            check()
            check()
            assertEquals(1, count("readiness_problem"))
            assertFailsWith<IllegalStateException> {
                tx.write<Unit> {
                    consume()
                    assertEquals(1, count("change_case"))
                    assertEquals(1, count("reservation_history"))
                    assertEquals(1, count("subscriber_receipt"))
                    error("rollback")
                }
            }
            assertEquals(0, count("change_case"))
            assertEquals(0, count("reservation_history"))
            assertEquals(0, count("subscriber_receipt"))
            assertTrue(changes.findRoomChanges("p", "A").isEmpty())
            consume()
            val saved = changes.findRoomChanges("p", "A").single()
            assertEquals(saved.version, changes.findRoomChangeById("p", "A", saved.id)?.version)
            assertTrue(changes.existsRoomChangeByProblemId("p", "A", saved.problemId))
            assertFalse(changes.existsRoomChangeByProblemId("p", "A", "missing"))
            assertEquals(null, changes.findRoomChangeById("p", "A", "missing"))
            for ((property, reservation) in listOf("p" to "B", "q" to "A")) {
                assertTrue(changes.findRoomChanges(property, reservation).isEmpty())
                assertEquals(null, changes.findRoomChangeById(property, reservation, saved.id))
                assertFalse(changes.existsRoomChangeByProblemId(property, reservation, saved.problemId))
            }
            assertTrue(saved.transitions.isEmpty())
            assertEquals(ChangeStage.REVIEW, saved.stage)
            assertTrue(saved.id.matches(Regex("[0-9a-f]{32}")))
            assertEquals("101", saved.originalRoom)
            assertEquals(0L, saved.version)
            jdbc.update("UPDATE change_case SET row_version=row_version+1 WHERE change_id=?", saved.id)
            assertTrue(saved.cancel(start, null))
            assertFalse(saved.cancel(start, null))
            assertEquals("cancelled", saved.transitions.single().result)
            val stale = assertFailsWith<RuntimeException> { changes.saveRoomChange(saved) }
            assertTrue(generateSequence<Throwable>(stale) { it.cause }.any { it is OptimisticLockException })
            assertEquals(ChangeStage.REVIEW, changes.findRoomChanges("p", "A").single().stage)
            assertEquals(saved.id, jdbc.queryForObject("SELECT change_id FROM reservation_history", String::class.java))
            check()
            assertEquals(1, count("change_case"))
            assertEquals(1, count("event_outbox"))
            assertTrue(queries.preApprovalRevocations(clock.instant()).isEmpty())
            replies.remove(booking)
            check()
            assertEquals(1, count("readiness_problem WHERE closed_at IS NULL"))
            sources()
            check()
            assertEquals(0, count("readiness_problem WHERE closed_at IS NULL"))
            assertEquals(1, count("change_case WHERE stage='review'"))
            replies[booking] = original.substringBefore("assignments") + "assignments\":[]}"
            check()
            consume()
            assertEquals(1, count("change_case WHERE original_room_id IS NULL"))
            sources()
            check()
            replies[booking] = original.replace("endsOn\":\"2026-12-18", "endsOn\":\"2026-12-17")
            check()
            consume()
            assertEquals(3, count("change_case"))
            val ordered = changes.findRoomChanges("p", "A").map { it.id }
            assertEquals(3, ordered.size)
            assertEquals(ordered.sorted(), ordered)
            assertTrue(queries.preApprovalRevocations(clock.instant()).isEmpty())
            sources()
            check()
            replies[room] = replies.getValue(room).replace("false", "true")
            check()
            assertEquals(1, count("arrival WHERE readiness='not-ready' AND priority='urgent'"))
            consume()
            assertEquals("101", queries.preApprovalRevocations(clock.instant()).single().room)
            clock.set(start.plusSeconds(119))
            assertEquals("101", queries.preApprovalRevocations(clock.instant()).single().room)
            clock.set(start.plusSeconds(120))
            assertTrue(queries.preApprovalRevocations(clock.instant()).isEmpty())
            assertEquals(4, count("reservation_history WHERE kind='room-change'"))
            sources()
            check()
            assertTrue(queries.preApprovalRevocations(clock.instant()).isEmpty())
            replies[room] = replies.getValue(room).replace("false", "true")
            check()
            assertEquals(5, count("readiness_problem"))
            jdbc.update("UPDATE arrival SET reservation_status='cancelled'")
            consume()
            assertEquals(4, count("change_case"))
            assertEquals(0, count("subscriber_receipt WHERE producer='pms'"))
            assertTrue(submissions.isEmpty())
        }

    private fun changeTables(jdbc: JdbcTemplate) {
        eventTables(jdbc)
        proposalTable(jdbc)
        historyTable(jdbc)
        jdbc.execute("ALTER TABLE reservation_history MODIFY change_id VARCHAR(128)")
        jdbc
            .execute(
                "ALTER TABLE change_case ADD problem_id VARCHAR(128) UNIQUE," +
                    " ADD original_room_id VARCHAR(128), ADD updated_at DATETIME(6), ADD row_version BIGINT DEFAULT 0," +
                    " ADD last_applied_generation BIGINT DEFAULT 0",
            )
        jdbc
            .execute(
                "CREATE TABLE readiness_problem(problem_id VARCHAR(128) PRIMARY KEY," +
                    "property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                    "target_key VARCHAR(128),reason_code VARCHAR(128),opened_at DATETIME(6),closed_at DATETIME(6)," +
                    "active TINYINT AS (IF(closed_at IS NULL,1,NULL))," +
                    " UNIQUE(property_id,reservation_id,target_key,reason_code,active))",
            )
    }

    @Test
    fun tc27And48And50Recommendations() =
        withSources { jdbc, tx, client ->
            changeTables(jdbc)
            val mapper = JsonMapper()
            val events = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
            val store = ReadinessFixture(jdbc, tx, eventBusOf())
            val queries = JdbcChangeIntake(jdbc)
            val create = commandBusOf(CreateRoomChangeCommandHandler(queries, changes, JdbcArrivalLock(jdbc, tx), clock))
            val intake = AssignmentProblemWorker(events, mapper, eventBusOf(AssignmentProblemEventHandler(create)), clock)
            val executor =
                commandBusOf(
                    ExecuteCheckCommandHandler(
                        tasks,
                        JdbcCheckQueue(jdbc),
                        store.finishBus,
                        tx,
                        JdbcArrivalLock(jdbc, tx),
                        clock,
                        PmsAdapterImpl(client, mapper),
                        HttpHousekeepingSource(client, mapper),
                        HttpGrantSource(client, mapper, GrantPageSize()),
                        HttpNoticeSource(client, mapper),
                        eventBusOf(IdentifyAssignmentProblemsEventHandler(JdbcAssignmentProblems(jdbc), events, mapper, store.assignment)),
                    ),
                )

            sources()
            replies[booking] = replies.getValue(booking).substringBefore("assignments") + "assignments\":[]}"
            val ticket = (store.start(StartCheckCommand("p", "A", "event"), start) as StartCheckResult.Started).ticket
            assertTrue(executor.execute(ExecuteCheckCommand(ticket.id)))
            assertTrue(events.relayNext(start))
            assertTrue(intake.runNext())
            val id = requireNotNull(jdbc.queryForObject("SELECT change_id FROM change_case", String::class.java))
            val source = HttpHousekeepingSource(client, mapper)
            var before: () -> Unit = {}
            val housekeeping =
                HousekeepingSource { property, roomId ->
                    assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                    before()
                    source.condition(property, roomId)
                }
            val lookup = CandidateEvidenceCollector(AvailabilityAdapterImpl(client, mapper), housekeeping, clock)
            val proposalState = JdbcProposalState(jdbc)
            val publish = commandBusOf(PublishProposalsCommandHandler(proposalState, changes, JdbcArrivalLock(jdbc, tx), clock))
            val proposals = ProposalRefreshWorker(publish, proposalState, lookup, clock)
            val rooms = "available-rooms?grade=G&checkInDate=2026-12-16&checkOutDate=2026-12-18"
            val candidate = "rooms/105/condition"
            val meta = """{"observedAt":"$start","sourceVersion":4,"snapshotId":"s","nextCursor":null,"items":"""
            replies[rooms] = meta + """[{"roomId":"105","grade":"G"},{"roomId":"106","grade":"H"}]}"""

            fun pending() = jdbc.queryForList("SELECT proposal_id FROM room_proposal WHERE status='pending'", String::class.java)

            fun reason() = jdbc.queryForObject("SELECT blocked_reason FROM change_case WHERE change_id=?", String::class.java, id)
            assertTrue(proposals.runNext())
            assertEquals("candidate-source-unknown", reason())
            assertFalse(proposals.runNext())
            assertTrue(pending().isEmpty())
            replies[candidate] = replies.getValue(room).replace("true", "false")
            assertEquals(1, proposals.refreshAll())
            assertEquals("no-eligible-room", reason())
            replies[candidate] = replies.getValue(room)
            before = { jdbc.update("UPDATE change_case SET row_version=row_version+1 WHERE change_id=?", id) }
            assertFalse(proposals.refresh(id))
            assertTrue(pending().isEmpty())
            before = {}
            val races = List(2) { CompletableFuture.supplyAsync { proposals.refresh(id) } }
            assertEquals(1, races.count { it.get(10, TimeUnit.SECONDS) })
            val first = pending().single()
            assertEquals(null, reason())
            assertFalse(proposals.refresh(id))
            replies.remove(candidate)
            assertTrue(proposals.refresh(id))
            assertEquals("candidate-source-unknown", reason())
            assertEquals(first, pending().single())
            replies[candidate] = replies.getValue(room)
            assertTrue(proposals.refresh(id))
            assertEquals(first, pending().single())
            replies[rooms] = meta + "[]}"
            assertTrue(proposals.refresh(id))
            assertTrue(pending().isEmpty())
            assertEquals("no-eligible-room", reason())
            replies[rooms] = meta + """[{"roomId":"105","grade":"G"},{"roomId":"107","grade":"G"}]}"""
            assertTrue(proposals.refresh(id))
            assertTrue(first != pending().single())
            assertEquals(
                "invalidated",
                jdbc.queryForObject("SELECT status FROM room_proposal WHERE proposal_id=?", String::class.java, first),
            )
            assertEquals(
                1,
                jdbc.queryForObject(
                    "SELECT COUNT(*) FROM room_proposal WHERE change_id=? AND status='pending' AND room_id='105' " +
                        "AND expected_reservation_version=1 AND check_in_date='2026-12-16' AND check_out_date='2026-12-18'",
                    Int::class.java,
                    id,
                ),
            )
            val current = pending().single()
            val revision = requireNotNull(requireNotNull(changes.findRoomChangeById("p", "A", id)).version)
            replies[candidate] = replies.getValue(room).replace("true", "false")
            replies["rooms/107/condition"] = replies.getValue(room)
            assertTrue(proposals.refresh(id))
            assertTrue(current != pending().single())
            val refreshed = requireNotNull(changes.findRoomChangeById("p", "A", id))
            assertTrue(requireNotNull(refreshed.version) > revision)
            assertEquals("107", refreshed.proposals.single { it.status == "pending" }.room)
            jdbc.update("UPDATE room_proposal SET status='approved' WHERE status='pending'")
            assertFalse(proposals.refresh(id))
            assertTrue(submissions.isEmpty())
        }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun tc25Tc31Tc49FinalVerdictFollowsLatestCheckAndExactNotice(withdrawn: Boolean) =
        withSources { jdbc, tx, client ->
            changeTables(jdbc)
            jdbc.update(
                "INSERT INTO change_case(property_id,reservation_id,stage,change_id,created_at,problem_id,updated_at," +
                    "confirmed_assignment_version,notice_id) VALUES('p','A','rechecking','c',NOW(),'problem',NOW(),2,'n')",
            )
            val mapper = JsonMapper()
            val events = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
            val history = JdbcReservationHistory(jdbc, JdbcArrivalLock(jdbc, tx))
            val store = ReadinessFixture(jdbc, tx, eventBusOf(CheckConcludedEventHandler(history)))
            val apply = commandBusOf(ApplyFinalCheckCommandHandler(JdbcFinalCheckState(jdbc), changes, JdbcArrivalLock(jdbc, tx)))
            val consumer = FinalCheckWorker(events, mapper, eventBusOf(ReadinessCheckCompletedEventHandler(apply)), clock)
            val publisher = PublishFinalCheckEventHandler(events, mapper)
            var before: (String) -> String? = { null }
            val executor =
                commandBusOf(
                    ExecuteCheckCommandHandler(
                        tasks,
                        JdbcCheckQueue(jdbc),
                        store.finishBus,
                        tx,
                        JdbcArrivalLock(jdbc, tx),
                        clock,
                        PmsAdapterImpl(client, mapper),
                        HttpHousekeepingSource(client, mapper),
                        HttpGrantSource(client, mapper, GrantPageSize()),
                        HttpNoticeSource(client, mapper),
                        eventBusOf(publisher),
                        listOf(CheckControl { before(it.trigger) }),
                    ),
                )

            fun run(
                trigger: String,
                key: String? = null,
            ): String {
                val notice = "n".takeIf { trigger == "final" }
                val request = StartCheckCommand("p", "A", trigger, key, notice, notice?.let { 2L })
                val ticket = (store.start(request, clock.instant()) as StartCheckResult.Started).ticket
                assertTrue(executor.execute(ExecuteCheckCommand(ticket.id)))
                return ticket.id
            }

            fun read(sql: String) = jdbc.queryForObject(sql, String::class.java)

            fun state() = read("SELECT stage FROM change_case")

            fun deliver() {
                assertTrue(events.relayNext(clock.instant()))
                assertFalse(events.relayNext(clock.instant()))
                assertTrue(consumer.runNext())
                assertFalse(consumer.runNext())
            }

            if (withdrawn) {
                sources()
                replies[room] = replies.getValue(room).replace("inspected\":true", "inspected\":false")
                run("final")
                assertEquals("rechecking", state())
                assertEquals("not-ready", read("SELECT readiness FROM arrival"))
                deliver()
                assertEquals("blocked", state())
                assertEquals("inspection-incomplete", read("SELECT blocked_reason FROM change_case"))
                assertEquals("inspection-incomplete", read("SELECT reason FROM reservation_history WHERE result='blocked'"))
                val old = requireNotNull(read("SELECT envelope_json FROM event_inbox"))
                sources()
                replies[notices] = replies.getValue(notices).replace("\"n\"", "\"another\"")
                run("event")
                deliver()
                assertEquals("notice-missing", read("SELECT blocked_reason FROM change_case"))
                assertEquals("2", read("SELECT last_applied_generation FROM change_case"))
                assertEquals("not-ready", read("SELECT readiness FROM arrival"))
                sources()
                run("event")
                deliver()
                assertEquals("completed", state())
                assertEquals("3", read("SELECT last_applied_generation FROM change_case"))
                receiver(jdbc, tx).receive(Envelope("readiness", "late", "p", "ReadinessCheckCompleted", old), clock.instant())
                assertTrue(consumer.runNext())
            } else {
                sources()
                before = { trigger ->
                    if (trigger == "manual") {
                        "source-failure"
                    } else {
                        CompletableFuture.supplyAsync { run("manual", "failure") }.get(10, TimeUnit.SECONDS)
                        null
                    }
                }
                val failed = run("final")
                assertEquals("superseded", read("SELECT status FROM readiness_check WHERE check_id='$failed'"))
                assertEquals("failed", read("SELECT status FROM readiness_check WHERE request_key='failure'"))
                assertFalse(events.relayNext(clock.instant()))
                assertEquals("rechecking", state())
                before = { trigger ->
                    if (trigger == "final") CompletableFuture.supplyAsync { run("manual", "replacement") }.get(10, TimeUnit.SECONDS)
                    null
                }
                val replaced = run("final")
                assertEquals("superseded", read("SELECT status FROM readiness_check WHERE check_id='$replaced'"))
                assertEquals("n", read("SELECT notice_id FROM readiness_check WHERE request_key='replacement'"))
                assertEquals("ready", read("SELECT readiness FROM arrival"))
                val payload = requireNotNull(read("SELECT envelope_json FROM event_outbox"))
                val unrelated = payload.replace("\"n\"", "\"other-notice\"")
                assertFalse(payload == unrelated)
                receiver(jdbc, tx).receive(Envelope("readiness", "other", "p", "ReadinessCheckCompleted", unrelated), clock.instant())
                assertTrue(consumer.runNext())
                assertEquals("rechecking", state())
                deliver()
                assertEquals("4", read("SELECT last_applied_generation FROM change_case"))
            }
            assertEquals("completed", state())
            assertEquals("1", read("SELECT COUNT(*) FROM reservation_history WHERE result='completed'"))
            assertTrue(submissions.isEmpty())
        }

    @Test
    fun tc10Tc13X04PeriodicChecksRefreshMissingEventsAndRespectLocalDay() =
        withSources { jdbc, tx, client ->
            jdbc.execute(
                "CREATE TABLE scheduled_property_check(property_id VARCHAR(10),check_id VARCHAR(100),local_date DATE,status VARCHAR(20)," +
                    "updated_at DATETIME(6),PRIMARY KEY(property_id,check_id))",
            )
            val mapper = JsonMapper()
            val store = ReadinessFixture(jdbc, tx, eventBusOf())
            val pms = PmsAdapterImpl(client, mapper)
            val checks =
                ExecuteCheckCommandHandler(
                    tasks,
                    JdbcCheckQueue(jdbc),
                    store.finishBus,
                    tx,
                    JdbcArrivalLock(jdbc, tx),
                    clock,
                    pms,
                    HttpHousekeepingSource(client, mapper),
                    HttpGrantSource(client, mapper, GrantPageSize()),
                    HttpNoticeSource(client, mapper),
                    eventBusOf(),
                )
            val batches = JdbcBatchQueue(jdbc)
            val repository = BatchRepositoryImpl(jdbc)
            val register =
                RegisterBatchArrivalCommandHandler(
                    repository,
                    BatchArrivalRepositoryImpl(jdbc),
                    store.starter(clock),
                    tx,
                    clock,
                )
            val handler = ExecuteBatchCommandHandler(batches, pms, repository, commandBusOf(register, checks), tx, clock)
            val worker = BatchWorker(batches, commandBusOf(ScheduleBatchCommandHandler(tx, repository, clock), handler), clock)
            val today = "reservations?arrivalDate=2026-12-16"

            fun read(sql: String) = jdbc.queryForObject(sql, String::class.java)

            fun tick(
                time: Instant,
                inspected: Boolean,
            ) {
                clock.set(time)
                sources()
                if (!inspected) replies[room] = replies.getValue(room).replace("true", "false")
                val row = replies.getValue(booking)
                val cancelled = row.replace("\"A\"", "\"B\"").replace("confirmed", "cancelled")
                replies[today] =
                    """{"snapshotId":"s","sourceVersion":4,"nextCursor":null,"observedAt":"$time","items":[$row,$cancelled,$row]}"""
                worker.scheduleCurrentMinute()
                worker.runPending()
                assertEquals("succeeded", read("SELECT status FROM scheduled_property_check ORDER BY updated_at DESC LIMIT 1"))
            }
            tick(start.minusSeconds(120), true)
            assertEquals("ready", read("SELECT readiness FROM arrival"))
            tick(start.minusSeconds(60), false)
            assertEquals("not-ready", read("SELECT readiness FROM arrival"))
            assertEquals("watch", read("SELECT priority FROM arrival"))
            tick(start, false)
            assertEquals("urgent", read("SELECT priority FROM arrival"))
            tick(start.plusSeconds(60), true)
            assertEquals("ready", read("SELECT readiness FROM arrival"))
            assertEquals("4", read("SELECT COUNT(*) FROM readiness_check WHERE status='completed' AND trigger_kind='scheduled'"))
            jdbc.update("UPDATE scheduled_property_check SET status='pending'")
            worker.runPending()
            assertEquals("4", read("SELECT check_generation FROM arrival"))
            assertEquals("4", read("SELECT COUNT(*) FROM scheduled_property_check WHERE status='succeeded'"))
            clock.set(Instant.parse("2026-12-16T15:00:00Z"))
            replies["reservations?arrivalDate=2026-12-17"] =
                """{"snapshotId":"s","sourceVersion":4,"nextCursor":null,"observedAt":"${clock.instant()}","items":[]}"""
            worker.scheduleCurrentMinute()
            worker.runPending()
            assertEquals("succeeded", read("SELECT status FROM scheduled_property_check WHERE local_date='2026-12-17'"))
            replies.clear()
            clock.set(clock.instant().plusSeconds(60))
            worker.scheduleCurrentMinute()
            worker.runPending()
            assertEquals("1", read("SELECT COUNT(*) FROM scheduled_property_check WHERE status='failed'"))
            assertEquals("4", read("SELECT check_generation FROM arrival"))
        }

    private fun exercise(
        jdbc: JdbcTemplate,
        tx: Transactions,
        client: HttpServiceClient,
    ) {
        val mapper = JsonMapper()
        val store = ReadinessFixture(jdbc, tx, eventBusOf())
        val queue = JdbcCheckQueue(jdbc)
        val changes = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        var before: (String) -> Unit = {}
        val executor =
            commandBusOf(
                ExecuteCheckCommandHandler(
                    tasks,
                    queue,
                    store.finishBus,
                    tx,
                    JdbcArrivalLock(jdbc, tx),
                    clock,
                    PmsAdapterImpl(client, mapper),
                    HttpHousekeepingSource(client, mapper),
                    HttpGrantSource(client, mapper, GrantPageSize()),
                    HttpNoticeSource(client, mapper),
                    eventBusOf(
                        object : EventHandler<CheckCompletedEvent> {
                            override fun handle(event: CheckCompletedEvent) {
                                assertTrue(TransactionSynchronizationManager.isActualTransactionActive())
                                if (event.cancelled) cancelled.add(event.work.ticket.id) else changes.add(event.work.ticket.id)
                            }
                        },
                    ),
                    listOf(
                        CheckControl {
                            assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                            before(it.ticket.id)
                            null
                        },
                    ),
                ),
            )

        fun checkId(): String {
            val request =
                StartCheckCommand(
                    "p",
                    "A",
                    "manual",
                    java.util.UUID
                        .randomUUID()
                        .toString(),
                )
            return (store.start(request, clock.instant()) as StartCheckResult.Started).ticket.id
        }

        fun field(
            id: String,
            name: String,
        ) = jdbc.queryForObject("SELECT $name FROM readiness_check WHERE check_id=?", String::class.java, id)

        fun reason(
            id: String,
            kind: String,
        ) = jdbc.queryForObject(
            "SELECT reason_code FROM condition_observation WHERE check_id=? AND condition_kind=?",
            String::class.java,
            id,
            kind,
        )

        fun run(verdict: String): String {
            val id = checkId()
            assertTrue(executor.execute(ExecuteCheckCommand(id)))
            assertFalse(executor.execute(ExecuteCheckCommand(id)))
            assertEquals(verdict, field(id, "verdict"))
            assertEquals(5, jdbc.queryForObject("SELECT COUNT(*) FROM condition_observation WHERE check_id=?", Int::class.java, id))
            return id
        }
        sources()
        run("ready")
        clock.set(start.plusSeconds(119))
        run("ready")
        clock.set(start.plusSeconds(120))
        assertEquals("expired", reason(run("not-ready"), "reservation"))
        sources()
        replies.remove(room)
        val failed = run("not-ready")
        assertEquals("source-unavailable", reason(failed, "housekeeping"))
        assertEquals(
            Timestamp.from(start),
            jdbc.queryForObject(
                "SELECT last_confirmed_at FROM condition_observation WHERE check_id=? AND condition_kind='housekeeping'",
                Timestamp::class.java,
                failed,
            ),
        )
        sources()
        run("ready")
        replies[grants] = replies.getValue(grants).replace("null", "\"next\"")
        assertEquals("source-unavailable", reason(run("not-ready"), "access"))
        sources()
        val overlap = """[{"roomId":"101","startsOn":"2026-12-17","endsOn":"2026-12-18"}]"""
        replies[booking] = replies.getValue(booking).replace("[]", overlap)
        assertEquals("overlapping-assignment", reason(run("not-ready"), "assignment"))
        sources()
        replies[notices] = replies.getValue(notices).replace("101", "102")
        assertEquals("notice-missing", reason(run("not-ready"), "notice"))
        sources()
        replies[grants] = replies.getValue(grants).replace("active", "revoked")
        assertEquals("grant-missing", reason(run("not-ready"), "access"))
        sources()
        replies[room] = replies.getValue(room).replace("false", "true")
        assertEquals("out-of-service", reason(run("not-ready"), "assignment"))
        assertEquals("urgent", jdbc.queryForObject("SELECT priority FROM arrival", String::class.java))
        sources()
        val older = checkId()
        var newer = ""
        before = { id ->
            if (id == older) {
                replies[room] = replies.getValue(room).replace("\"inspected\":true", "\"inspected\":false")
                newer = CompletableFuture.supplyAsync { run("not-ready") }.get(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(executor.execute(ExecuteCheckCommand(older)))
        assertEquals("superseded", field(older, "status"))
        assertEquals(newer, field(older, "superseded_by"))
        assertEquals("inspection-incomplete", reason(newer, "housekeeping"))
        assertFalse(changes.contains(older))
        assertEquals(newer, changes.last())
        val changed = checkId()
        before = {
            if (it == changed) jdbc.update("UPDATE arrival SET reservation_version=2")
        }
        assertTrue(executor.execute(ExecuteCheckCommand()))
        assertEquals("superseded", field(changed, "status"))
        assertTrue(executor.execute(ExecuteCheckCommand()))
        assertFalse(executor.execute(ExecuteCheckCommand()))
        assertEquals("not-ready", field(requireNotNull(field(changed, "superseded_by")), "verdict"))
        assertEquals(2L, jdbc.queryForObject("SELECT reservation_version FROM arrival", Long::class.java))
        replies[booking] =
            replies.getValue(booking).replace("confirmed", "cancelled").replace("\"reservationVersion\":1", "\"reservationVersion\":3")
        val cancellation = run("excluded")
        assertEquals(listOf(cancellation), cancelled)
        assertFalse(changes.contains(cancellation))
        assertEquals("cancelled", jdbc.queryForObject("SELECT reservation_status FROM arrival", String::class.java))
    }
}
