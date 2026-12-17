package stayready

import com.sun.net.httpserver.HttpServer
import com.zaxxer.hikari.HikariDataSource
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
import stayready.readiness.application.command.ExecuteCheckCommand
import stayready.readiness.application.command.ExecuteCheckCommandHandler
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.event.ScheduleRecheckEventHandler
import stayready.readiness.infrastructure.JdbcCheckQueue
import stayready.readiness.infrastructure.PmsAdapterImpl
import stayready.readiness.infrastructure.VirtualCheckTasks
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.clock.application.VirtualClock
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.ServiceResponse
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.application.HousekeepingSource
import stayready.shared.integration.infrastructure.HttpGrantSource
import stayready.shared.integration.infrastructure.HttpHousekeepingSource
import stayready.shared.integration.infrastructure.HttpNoticeSource
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IoBoundaryTests {
    private val clock = VirtualClock(Instant.parse("2026-12-16T06:30:00Z"))
    private val replies = mutableMapOf<String, String>()
    private val booking = "reservations/A"
    private val room = "rooms/101/condition"
    private val grants = "grants?reservationId=A&limit=50"
    private val notices = "notices?reservationId=A&assignmentVersion=2"
    private val threads = ConcurrentHashMap<String, Thread>()
    private val observed = ConcurrentLinkedQueue<String>()
    private val errors = ConcurrentLinkedQueue<Throwable>()

    private fun checkLocks(
        pool: HikariDataSource,
        operation: Boolean,
    ) {
        assertEquals(0, pool.hikariPoolMXBean.activeConnections)
        pool.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement ->
                    val tables = mutableListOf("arrival", "readiness_check", "change_case")
                    if (operation) tables.addAll(listOf("operation", "operation_attempt"))
                    for (table in tables) {
                        statement.executeQuery("SELECT * FROM $table FOR UPDATE NOWAIT").use { rows -> assertTrue(rows.next(), table) }
                    }
                }
            } finally {
                connection.rollback()
            }
        }
    }

    private fun observedClient(http: HttpServiceClient) =
        object : ServiceClient {
            override fun exchange(
                service: String,
                propertyId: String,
                path: List<String>,
                query: Map<String, String>,
                method: String,
                body: String?,
            ): ServiceResponse? {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                threads[path.first()] = Thread.currentThread()
                return http.exchange(service, propertyId, path, query, method, body)
            }
        }

    private fun withDatabase(run: (JdbcTemplate, Transactions, HikariDataSource) -> Unit) {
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
                val pool = context.getBean(HikariDataSource::class.java)
                schema(jdbc)
                sources()
                run(jdbc, tx, pool)
            }
        }
    }

    @Test
    fun overlapAndCancelIndependentReads() =
        withDatabase { jdbc, tx, _ ->
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val interrupted = CountDownLatch(1)
            val paths = ConcurrentLinkedQueue<String>()
            var mode = "warmup"
            val client =
                object : ServiceClient {
                    override fun exchange(
                        service: String,
                        propertyId: String,
                        path: List<String>,
                        query: Map<String, String>,
                        method: String,
                        body: String?,
                    ): ServiceResponse? {
                        val key =
                            when (path.first()) {
                                "reservations" -> booking
                                "rooms" -> room
                                "grants" -> grants
                                "notices" -> notices
                                else -> error(service)
                            }
                        paths.add(key)
                        if (key == booking) {
                            if (mode == "timeout") Thread.sleep(600)
                        } else {
                            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                            try {
                                if (mode == "overlap") Thread.sleep(180)
                                if (mode == "timeout" && key == grants) Thread.sleep(3000)
                                if (mode == "partial" && key == room) return null
                            } catch (_: InterruptedException) {
                                interrupted.countDown()
                                return null
                            } finally {
                                active.decrementAndGet()
                            }
                        }
                        return ServiceResponse(200, replies.getValue(key))
                    }
                }
            VirtualCheckTasks().use { tasks ->
                fun measure(
                    name: String,
                    verdict: String,
                ): Long {
                    mode = name
                    paths.clear()
                    val start = System.nanoTime()
                    checkArrival(jdbc, tx, client, tasks, name, verdict)
                    val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                    assertEquals(booking, paths.first())
                    return millis
                }
                measure("warmup", "ready")
                measure("partial", "not-ready")
                val elapsed = measure("overlap", "ready")
                val concurrent = peak.get()
                val total = measure("timeout", "not-ready")
                val cancelled = interrupted.await(200, TimeUnit.MILLISECONDS)
                jdbc.update("UPDATE arrival SET reservation_version=2")
                measure("stale", "not-ready")
                assertEquals(listOf(booking), paths.toList())
                val stats = "overlap=${elapsed}ms peak=$concurrent timeout=${total}ms interrupted=$cancelled active=$active"
                println(stats)
                assertEquals(3, concurrent, stats)
                assertTrue(elapsed < 540, stats)
                assertTrue(total < 1450, stats)
                assertTrue(cancelled, stats)
                assertEquals(0, active.get(), stats)
            }
        }

    @Test
    fun releaseBeforeQuerySubmitAndRecovery() =
        withDatabase { jdbc, tx, pool ->
            operationTables(jdbc)
            jdbc.update("INSERT INTO change_case VALUES ('p','A','completed','c',NOW(),NULL,NULL,NULL)")
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { request ->
                request.use {
                    val path = it.requestURI.toString().substringAfter("/properties/p/")
                    it.requestBody.readAllBytes()
                    runCatching { checkLocks(pool, path.startsWith("access-revocations")) }.onFailure { error -> errors.add(error) }
                    observed.add("${it.requestMethod} $path")
                    val bytes = (replies[path] ?: "{}").toByteArray()
                    it.sendResponseHeaders(if (path in replies) 200 else 503, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
            server.start()
            try {
                val url = "http://127.0.0.1:${server.address.port}"
                val urls = """{"pms":"$url","housekeeping":"$url","access":"$url","messaging":"$url"}"""
                val env = MockEnvironment().withProperty("E2E_URLS", urls).withProperty("E2E_TOKENS", """{"worker":"token"}""")
                HttpServiceClient(env, JsonMapper()).use { http ->
                    val client = observedClient(http)
                    VirtualCheckTasks().use { checkArrival(jdbc, tx, client, it) }
                    assertEquals(Thread.currentThread(), threads["reservations"])
                    assertTrue(requireNotNull(threads["grants"]) !== Thread.currentThread())
                    assertEquals(setOf(booking, room, grants, notices).map { "GET $it" }.sorted(), observed.sorted())
                    observed.clear()
                    handoff(jdbc, tx, client)
                    errors.peek()?.let { throw it }
                }
            } finally {
                server.stop(0)
            }
        }

    private fun checkArrival(
        jdbc: JdbcTemplate,
        tx: Transactions,
        client: ServiceClient,
        tasks: VirtualCheckTasks,
        key: String = "key",
        verdict: String = "ready",
    ) {
        val mapper = JsonMapper()
        val store = ReadinessFixture(jdbc, tx, eventBusOf())
        val queue = JdbcCheckQueue(jdbc)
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
                    eventBusOf(),
                ),
            )
        val request = StartCheckCommand("p", "A", "manual", key)
        val id = (store.start(request, clock.instant()) as StartCheckResult.Started).ticket.id
        assertTrue(executor.execute(ExecuteCheckCommand(id)))
        assertEquals(verdict, jdbc.queryForObject("SELECT verdict FROM readiness_check WHERE check_id=?", String::class.java, id))
    }

    private fun handoff(
        jdbc: JdbcTemplate,
        tx: Transactions,
        client: ServiceClient,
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
        val key =
            requireNotNull(ledger.schedule(Command("p", "A", "access-revocation", 2, "old", """{"grantId":"old"}"""), clock.instant()))
        val path = "access-revocations/$key"
        assertTrue(worker().execute(ExecuteOperationCommand(key)))
        assertEquals("unknown", jdbc.queryForObject("SELECT status FROM operation", String::class.java))
        clock.advance(Duration.ofSeconds(5))
        replies[path] = """{"id":"$key","lastAttemptNo":0,"updatedAt":"${clock.instant()}","status":"succeeded","grantId":"old"}"""
        assertTrue(worker().execute(ExecuteOperationCommand(key)))
        assertEquals("succeeded", jdbc.queryForObject("SELECT status FROM operation", String::class.java))
        assertFalse(worker().execute(ExecuteOperationCommand(key)))
        assertEquals(listOf("PUT $path", "GET $path"), observed.toList())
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
}
