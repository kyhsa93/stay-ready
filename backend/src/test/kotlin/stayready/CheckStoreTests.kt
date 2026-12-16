package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.platform.application.Transactions
import stayready.platform.infrastructure.MySqlConfiguration
import stayready.readiness.application.command.ExecuteCheckResult
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.readiness.infrastructure.JdbcCheckStore
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CheckStoreTests {
    @Test
    fun guardsLatestGenerationAndEffects() {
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
                jdbc.execute("ALTER TABLE arrival ADD check_in_date DATE DEFAULT '2026-12-16'")
                jdbc.execute("CREATE TABLE property(property_id VARCHAR(10),time_zone VARCHAR(40))")
                jdbc.update("INSERT INTO property VALUES ('p','Asia/Seoul')")
                val store = JdbcCheckStore(jdbc, tx) {}
                val now = Instant.parse("2026-12-16T06:00:00Z")

                fun manual(key: String) = store.start(StartCheckCommand("p", "A", "manual", key), now)

                fun ticket(key: String) = (manual(key) as StartCheckResult.Started).ticket

                fun field(
                    id: String,
                    column: String,
                ) = jdbc.queryForObject(
                    "SELECT $column FROM readiness_check WHERE check_id=?",
                    String::class.java,
                    id,
                )
                val earliest = ticket("k0")
                val old = ticket("k1")
                val latest = ticket("k2")
                val ready = ExecuteCheckResult.Verdict("ready", "normal")
                val blocked = ExecuteCheckResult.Verdict("not-ready", "urgent")
                assertEquals(StartCheckResult.Replay(old.id), manual("k1"))
                assertFailsWith<IllegalStateException> {
                    store.finish(latest, now, blocked) { error("rollback") }
                }
                assertEquals("pending", field(latest.id, "status"))
                assertEquals("ready", jdbc.queryForObject("SELECT readiness FROM arrival", String::class.java))
                var effects = 0
                assertEquals(true, store.finish(latest, now, blocked) { effects++ })
                assertEquals(false, store.finish(old, now, ready) { effects++ })
                assertEquals(false, store.finish(latest, now, ready) { effects++ })
                assertEquals("superseded", field(old.id, "status"))
                assertEquals(latest.id, field(old.id, "superseded_by"))
                assertEquals(false, store.finish(earliest, now, ready) { effects++ })
                assertEquals(old.id, field(earliest.id, "superseded_by"))
                assertEquals("not-ready", jdbc.queryForObject("SELECT readiness FROM arrival", String::class.java))
                val changed = ticket("k3")
                jdbc.update("UPDATE arrival SET assignment_version=NULL")
                assertEquals(false, store.finish(changed, now, ready) { effects++ })
                assertEquals("pending", field(requireNotNull(field(changed.id, "superseded_by")), "status"))
                val version = ticket("k4")
                jdbc.update("UPDATE arrival SET reservation_version=2")
                assertEquals(false, store.finish(version, now, ready) { effects++ })
                assertEquals("superseded", field(version.id, "status"))
                val failed = ticket("k5")
                assertEquals(false, store.finish(failed, now, ExecuteCheckResult.Failed("unavailable")) { effects++ })
                assertEquals("failed", field(failed.id, "status"))
                val cancelled = ticket("k6")
                jdbc.update("UPDATE arrival SET reservation_status='cancelled',readiness='excluded'")
                assertEquals(false, store.finish(cancelled, now, ready) { effects++ })
                assertEquals("excluded", field(cancelled.id, "verdict"))
                assertEquals(StartCheckResult.Replay(cancelled.id), manual("k6"))
                assertEquals(StartCheckResult.Ineligible, manual("k7"))
                assertEquals(1, effects)
            }
        }
    }
}
