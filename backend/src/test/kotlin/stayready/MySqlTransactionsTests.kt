package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.arrival.infrastructure.JdbcArrivalLock
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.sql.SQLException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MySqlTransactionsTests {
    @Test
    fun commitRollbackAndConsistentRead() {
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
                context.register(MySqlConfiguration::class.java, JdbcArrivalLock::class.java)
                context.refresh()
                val jdbc = context.getBean(JdbcTemplate::class.java)
                val lock = context.getBean(ArrivalLock::class.java)
                val tx = context.getBean(Transactions::class.java)
                val deadlock = IllegalStateException(SQLException("deadlock", "40001", 1213))
                tx.write { assertFalse(tx.rolledBackByDeadlock(deadlock)) }
                assertTrue(tx.rolledBackByDeadlock(deadlock))
                assertFalse(tx.rolledBackByDeadlock(IllegalStateException(SQLException("timeout", "HY000", 1205))))
                assertFalse(tx.rolledBackByDeadlock(IllegalStateException(SQLException("other", "40001", 0))))
                assertEquals(
                    0,
                    jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()", Int::class.java),
                )
                for (invalid in listOf("", "   ")) {
                    assertFailsWith<IllegalArgumentException> { lock.withArrivalLock(invalid, "A") { Unit } }
                    assertFailsWith<IllegalArgumentException> { lock.withArrivalLock("p1", invalid) { Unit } }
                }
                jdbc.execute(
                    "CREATE TABLE arrival (property_id VARCHAR(10), reservation_id VARCHAR(10), " +
                        "revision INT, PRIMARY KEY(property_id, reservation_id)) ENGINE=InnoDB",
                )
                tx.write { jdbc.update("INSERT INTO arrival VALUES ('p1','A',1)") }

                fun read() = jdbc.queryForObject("SELECT revision FROM arrival", Int::class.java)

                fun change() = jdbc.update("UPDATE arrival SET revision=revision+1")

                assertNull(lock.withArrivalLock("p2", "A") { change() })
                assertFailsWith<IllegalStateException> {
                    lock.withArrivalLock<Unit>("p1", "A") {
                        change()
                        error("rollback")
                    }
                }
                assertFailsWith<IllegalStateException> {
                    tx.write<Unit> {
                        assertEquals(1, lock.withArrivalLock("p1", "A") { change() })
                        assertEquals(2, read())
                        error("outer rollback")
                    }
                }
                tx.snapshot {
                    assertEquals(1, read())
                    val update = CompletableFuture.supplyAsync { lock.withArrivalLock("p1", "A") { change() } }
                    assertEquals(1, update.get(10, TimeUnit.SECONDS))
                    assertEquals(1, read())
                }
                assertEquals(2, read())
            }
        }
    }
}
