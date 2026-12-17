package stayready

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.change.application.command.ChangeIntakeState
import stayready.change.application.command.RevocationState
import stayready.change.application.command.RevokeGrantsCommandHandler
import stayready.change.application.support.GrantReviewSources
import stayready.change.application.worker.GrantReviewWorker
import stayready.change.domain.GrantReview
import stayready.change.infrastructure.JdbcRevocationState
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.http.application.Snapshot
import stayready.shared.integration.application.GrantRecord
import stayready.shared.integration.application.GrantSource
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@EnabledIfEnvironmentVariable(named = "RUN_GRANT_SCAN", matches = "1")
class GrantScanLoadTests {
    @Test
    fun blockedPrefixWithOneClearAssignment() {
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
                val lock = JdbcArrivalLock(jdbc, context.getBean(Transactions::class.java))
                populate(jdbc)
                for (legacy in listOf(true, false)) {
                    measure(jdbc, lock, legacy)
                    assertEquals(1, jdbc.update("UPDATE change_case SET stage='awaiting-confirmations' WHERE stage='preparing-access'"))
                }
            }
        }
    }

    private fun populate(jdbc: JdbcTemplate) {
        jdbc.execute(
            "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_generation BIGINT," +
                "assignment_version BIGINT,reservation_status VARCHAR(20),room_id VARCHAR(20),PRIMARY KEY(property_id,reservation_id))",
        )
        jdbc.execute(
            "CREATE TABLE change_case(change_id VARCHAR(10) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "stage VARCHAR(30),confirmed_assignment_version BIGINT,created_at DATETIME)",
        )
        jdbc.execute("CREATE TABLE room_proposal(change_id VARCHAR(10) PRIMARY KEY,room_id VARCHAR(20),status VARCHAR(20))")
        jdbc.execute(
            "INSERT INTO arrival WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<1000) " +
                "SELECT 'p1',LPAD(n,4,'0'),1,1,'confirmed',LPAD(n,4,'0') FROM ids",
        )
        jdbc.execute(
            "INSERT INTO change_case SELECT reservation_id,property_id,reservation_id,'awaiting-confirmations',1,'2026-01-01' FROM arrival",
        )
        jdbc.execute("INSERT INTO room_proposal SELECT reservation_id,room_id,'approved' FROM arrival")
    }

    private class MeasuredState(
        private val jdbc: JdbcTemplate,
        private val legacy: Boolean,
        private val state: RevocationState = JdbcRevocationState(jdbc),
    ) : RevocationState by state {
        var rows = 0

        override fun confirmedAssignments(
            after: String?,
            changeId: String?,
        ): List<GrantReview> {
            val page =
                if (legacy) {
                    jdbc.query(
                        "SELECT a.property_id,a.reservation_id,c.change_id,a.room_id,a.assignment_version,a.check_generation " +
                            "FROM change_case c " +
                            "JOIN arrival a USING(property_id,reservation_id) JOIN room_proposal p USING(change_id) " +
                            "WHERE c.stage IN ('awaiting-confirmations','preparing-access') " +
                            "AND c.confirmed_assignment_version=a.assignment_version " +
                            "AND p.room_id=a.room_id AND p.status='approved' AND a.reservation_status='confirmed' " +
                            "ORDER BY c.created_at,c.change_id",
                        { rs, _ ->
                            GrantReview(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getLong(5),
                                true,
                                rs.getLong(6),
                            )
                        },
                    )
                } else {
                    state.confirmedAssignments(after, changeId)
                }
            rows += page.size
            return if (legacy && changeId != null) page.filter { it.changeId == changeId } else page
        }
    }

    private fun measure(
        jdbc: JdbcTemplate,
        lock: JdbcArrivalLock,
        legacy: Boolean,
    ) {
        val state = MeasuredState(jdbc, legacy)
        var calls = 0
        val clock = Clock.systemUTC()
        val grants =
            object : GrantSource {
                override fun grants(
                    propertyId: String,
                    reservationId: String,
                    assignmentVersion: Long?,
                ): Snapshot<GrantRecord> {
                    calls++
                    if (reservationId != "1000") return Snapshot.Unknown
                    return Snapshot.Complete("clear", 1, clock.instant(), emptyList())
                }
            }
        val reviews = GrantReviewSources(Mockito.mock(ChangeIntakeState::class.java), state, grants, clock)
        val handler = RevokeGrantsCommandHandler(reviews, Mockito.mock(CommandBus::class.java), lock, clock, JsonMapper())
        val worker = GrantReviewWorker(reviews, commandBusOf(handler), lock)
        var ticks = 0
        var firstRows = 0
        var firstCalls = 0
        val start = System.nanoTime()
        do {
            val done =
                worker.runNext {
                    assertEquals("1000", it.changeId)
                    jdbc.update("UPDATE change_case SET stage='preparing-access' WHERE change_id=?", it.changeId) == 1
                }
            ticks++
            if (ticks == 1) {
                firstRows = state.rows
                firstCalls = calls
            }
            assertTrue(ticks <= 63)
        } while (!done)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        println(
            "legacy=$legacy ticks=$ticks firstRows=$firstRows firstCalls=$firstCalls rows=${state.rows} calls=$calls elapsedMs=$elapsed",
        )
        assertEquals(if (legacy) 1 else 63, ticks)
        assertEquals(if (legacy) 1001000 else 2000, state.rows)
        assertEquals(if (legacy) 1000 else 16, firstCalls)
        assertEquals(1000, calls)
    }
}
