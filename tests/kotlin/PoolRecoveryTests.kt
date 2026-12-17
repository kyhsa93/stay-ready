package stayready

import com.sun.net.httpserver.HttpServer
import com.zaxxer.hikari.HikariDataSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.readiness.application.command.ExecuteCheckCommand
import stayready.readiness.application.command.ExecuteCheckCommandHandler
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.application.event.ScheduleHousekeepingAlertEventHandler
import stayready.readiness.infrastructure.JdbcCheckQueue
import stayready.readiness.infrastructure.JdbcDailyArrivals
import stayready.readiness.infrastructure.JdbcHousekeepingDelays
import stayready.readiness.infrastructure.PmsAdapterImpl
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.clock.application.VirtualClock
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.infrastructure.HttpGrantSource
import stayready.shared.integration.infrastructure.HttpHousekeepingSource
import stayready.shared.integration.infrastructure.HttpNoticeSource
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.sql.SQLTransientConnectionException
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PoolRecoveryTests {
    private fun env() =
        MockEnvironment()
            .withProperty("MYSQL_HOST", "localhost")
            .withProperty("MYSQL_PORT", "3306")
            .withProperty("MYSQL_DATABASE", "mock")
            .withProperty("MYSQL_USER", "mock")
            .withProperty("MYSQL_PWD", "mock")

    @Test
    fun invalidSettings() {
        for ((key, value) in listOf(
            "MAX_SIZE" to "0",
            "MIN_IDLE" to "3",
            "MIN_IDLE" to "-1",
            "MAX_SIZE" to "",
            "CONNECTION_TIMEOUT_MS" to "249",
            "MAX_LIFETIME_MS" to "29999",
            "MAX_LIFETIME_MS" to "2147483648",
        )) {
            val settings = env().withProperty("MYSQL_POOL_MAX_SIZE", "2").withProperty("MYSQL_POOL_$key", value)
            assertFailsWith<IllegalArgumentException>("$key=$value") {
                MySqlConfiguration().dataSource(settings).close()
            }
        }
    }

    @Test
    fun defaultBudget() {
        MySqlConfiguration().dataSource(env()).use {
            assertEquals(10, it.maximumPoolSize)
            assertEquals(10, it.minimumIdle)
            assertEquals(30000L, it.connectionTimeout)
            assertEquals(1800000L, it.maxLifetime)
        }
        MySqlConfiguration().dataSource(env().withProperty("MYSQL_POOL_MAX_SIZE", "3")).use {
            assertEquals(3, it.minimumIdle)
        }
    }

    private val start = Instant.parse("2026-12-16T05:00:01Z")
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

    @AfterEach
    fun close() = server.stop(0)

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
                        .withProperty("MYSQL_POOL_MAX_SIZE", "2")
                        .withProperty("MYSQL_POOL_MIN_IDLE", "0")
                        .withProperty("MYSQL_POOL_CONNECTION_TIMEOUT_MS", "500")
                        .withProperty("MYSQL_POOL_MAX_LIFETIME_MS", "60000")
                context.register(MySqlConfiguration::class.java)
                context.refresh()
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
    fun concurrentReadAndWorkerRecover() =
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
                        stayready.readiness.application.CheckTasks { it.run() },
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
            val pool = jdbc.dataSource as HikariDataSource
            assertEquals(2, pool.maximumPoolSize)
            assertEquals(0, pool.minimumIdle)
            assertEquals(500L, pool.connectionTimeout)
            assertEquals(60000L, pool.maxLifetime)
            sources()
            replies[room] = replies.getValue(room).replace("null", "\"staff\"").replace("\"cleaned\":true", "\"cleaned\":false")

            fun read() = JdbcDailyArrivals(jdbc).findAll("p", LocalDate.parse("2026-12-16")).single().readiness

            fun ticket() = (store.start(StartCheckCommand("p", "A", "event"), clock.instant()) as StartCheckResult.Started).ticket
            val work = ticket()

            fun count(table: String) = jdbc.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java)
            Executors.newVirtualThreadPerTaskExecutor().use { executor ->
                pool.connection.use {
                    pool.connection.use {
                        val calls = listOf<() -> Any>({ read() }, { checks.execute(ExecuteCheckCommand(work.id)) })
                        val failures = calls.map { call -> executor.submit<Throwable?> { runCatching(call).exceptionOrNull() } }
                        val mx = pool.hikariPoolMXBean
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                        while (mx.threadsAwaitingConnection < 2 && System.nanoTime() < deadline) Thread.sleep(5)
                        assertEquals(2, mx.threadsAwaitingConnection)
                        assertEquals(2, mx.totalConnections)
                        for (future in failures) {
                            val failure = future.get(3, TimeUnit.SECONDS)
                            assertTrue(
                                generateSequence(failure) { it.cause }.any { it is SQLTransientConnectionException },
                                failure.toString(),
                            )
                        }
                    }
                }
            }
            assertEquals(0, count("readiness_check WHERE status='completed'"))
            assertEquals(0, count("event_outbox"))
            assertEquals("ready", read())
            assertTrue(checks.execute(ExecuteCheckCommand(work.id)))
            assertTrue(checks.execute(ExecuteCheckCommand(ticket().id)))
            assertEquals(1, count("event_outbox WHERE event_type='HousekeepingAlertBecameDue'"))
            assertEquals(1, count("arrival WHERE priority='watch'"))
        }
}
