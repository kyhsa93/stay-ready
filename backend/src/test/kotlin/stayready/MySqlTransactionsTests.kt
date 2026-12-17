package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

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
                context.register(MySqlConfiguration::class.java)
                context.refresh()
                val jdbc = context.getBean(JdbcTemplate::class.java)
                val tx = context.getBean(Transactions::class.java)
                assertEquals(
                    0,
                    jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()", Int::class.java),
                )
                for (invalid in listOf("", "   ")) {
                    assertFailsWith<IllegalArgumentException> { tx.withArrivalLock(invalid, "A") { Unit } }
                    assertFailsWith<IllegalArgumentException> { tx.withArrivalLock("p1", invalid) { Unit } }
                }
                jdbc.execute(
                    "CREATE TABLE arrival (property_id VARCHAR(10), reservation_id VARCHAR(10), " +
                        "revision INT, PRIMARY KEY(property_id, reservation_id)) ENGINE=InnoDB",
                )
                tx.write { jdbc.update("INSERT INTO arrival VALUES ('p1','A',1)") }

                fun read() = jdbc.queryForObject("SELECT revision FROM arrival", Int::class.java)

                fun change() = jdbc.update("UPDATE arrival SET revision=revision+1")

                assertNull(tx.withArrivalLock("p2", "A") { change() })
                assertFailsWith<IllegalStateException> {
                    tx.withArrivalLock<Unit>("p1", "A") {
                        change()
                        error("rollback")
                    }
                }
                tx.snapshot {
                    assertEquals(1, read())
                    val update = CompletableFuture.supplyAsync { tx.withArrivalLock("p1", "A") { change() } }
                    assertEquals(1, update.get(10, TimeUnit.SECONDS))
                    assertEquals(1, read())
                }
                assertEquals(2, read())
            }
        }
    }
}
