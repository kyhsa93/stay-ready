package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.mysql.MySQLContainer
import stayready.platform.application.GrantPageSize
import stayready.platform.application.Transactions
import stayready.platform.application.VirtualClock
import stayready.platform.infrastructure.HttpGrantSource
import stayready.platform.infrastructure.HttpHousekeepingSource
import stayready.platform.infrastructure.HttpNoticeSource
import stayready.platform.infrastructure.HttpServiceClient
import stayready.platform.infrastructure.MySqlConfiguration
import stayready.readiness.application.CancellationEffect
import stayready.readiness.application.CheckAcceptance
import stayready.readiness.application.CheckControl
import stayready.readiness.application.CheckEffect
import stayready.readiness.application.CheckExecutor
import stayready.readiness.application.CheckRequest
import stayready.readiness.infrastructure.HttpPmsSource
import stayready.readiness.infrastructure.JdbcCheckQueue
import stayready.readiness.infrastructure.JdbcCheckStore
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckExecutorTests {
    private val start = Instant.parse("2026-12-16T06:30:00Z")
    private val clock = VirtualClock(start)
    private val base = "/api/v1/properties/p/"
    private val room = "rooms/101/condition"
    private val booking = "reservations/A"
    private val grants = "grants?reservationId=A&limit=50"
    private val notices = "notices?reservationId=A&assignmentVersion=2"
    private val replies = ConcurrentHashMap<String, String>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext(base) { exchange ->
                exchange.use {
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
        jdbc.update("UPDATE arrival SET room_id='101',check_in_at='2026-12-16 07:00:00'")
        jdbc.execute(
            "CREATE TABLE condition_observation(check_id VARCHAR(128),condition_kind VARCHAR(30),status VARCHAR(20)," +
                "reason_code VARCHAR(64),source_id VARCHAR(128),source_version BIGINT,observed_at DATETIME(6)," +
                "last_confirmed_at DATETIME(6),evidence_json JSON,PRIMARY KEY(check_id,condition_kind))",
        )
        jdbc.execute(
            "CREATE TABLE change_case(property_id VARCHAR(10),reservation_id VARCHAR(10),stage VARCHAR(30)," +
                "change_id VARCHAR(128),created_at DATETIME(6),blocked_reason VARCHAR(64))",
        )
    }

    @Test
    fun rechecksUsingLiveSourcesAndCommitsOnlyLatestResults() {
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
                schema(jdbc)
                val url = "http://127.0.0.1:${server.address.port}"
                val urls = """{"pms":"$url","housekeeping":"$url","access":"$url","messaging":"$url"}"""
                val env = MockEnvironment().withProperty("E2E_URLS", urls).withProperty("E2E_TOKENS", """{"worker":"token"}""")
                HttpServiceClient(env, JsonMapper()).use { client -> exercise(jdbc, tx, client) }
            }
        }
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        tx: Transactions,
        client: HttpServiceClient,
    ) {
        val mapper = JsonMapper()
        val store = JdbcCheckStore(jdbc, tx)
        val queue = JdbcCheckQueue(jdbc, mapper)
        val changes = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        var before: (String) -> Unit = {}
        val executor =
            CheckExecutor(
                queue,
                store,
                tx,
                clock,
                HttpPmsSource(client, mapper),
                HttpHousekeepingSource(client, mapper),
                HttpGrantSource(client, mapper, GrantPageSize()),
                HttpNoticeSource(client, mapper),
                listOf(
                    CheckEffect {
                        assertTrue(TransactionSynchronizationManager.isActualTransactionActive())
                        changes.add(it.work.ticket.id)
                    },
                ),
                listOf(
                    CheckControl {
                        assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                        before(it.ticket.id)
                        null
                    },
                ),
                listOf(CancellationEffect { cancelled.add(it.work.ticket.id) }),
            )

        fun checkId(): String {
            val request =
                CheckRequest(
                    "p",
                    "A",
                    "manual",
                    java.util.UUID
                        .randomUUID()
                        .toString(),
                )
            return (store.start(request, clock.instant()) as CheckAcceptance.Started).ticket.id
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
            assertTrue(executor.run(id))
            assertFalse(executor.run(id))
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
                newer = run("not-ready")
            }
        }
        assertTrue(executor.run(older))
        assertEquals("superseded", field(older, "status"))
        assertEquals(newer, field(older, "superseded_by"))
        assertEquals("inspection-incomplete", reason(newer, "housekeeping"))
        assertFalse(changes.contains(older))
        assertEquals(newer, changes.last())
        val changed = checkId()
        before = {
            if (it == changed) jdbc.update("UPDATE arrival SET reservation_version=2")
        }
        assertTrue(executor.runNext())
        assertEquals("superseded", field(changed, "status"))
        assertTrue(executor.runNext())
        assertFalse(executor.runNext())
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
