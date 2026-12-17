package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.dao.TransientDataAccessResourceException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Envelope
import stayready.delivery.domain.Receipt
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.shared.cqrs.application.Command
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.time.Instant
import kotlin.test.assertEquals

class OutboxRecoveryTests {
    private val now = Instant.parse("2026-12-16T06:00:00Z")
    private val event = Envelope("readiness", "race", "p", "ReadinessCheckCompleted", """{"key":1}""")

    private fun database(test: (JdbcTemplate, Transactions) -> Unit) {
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
                eventTables(jdbc)
                test(jdbc, tx)
            }
        }
    }

    private fun JdbcTemplate.number(sql: String) = queryForObject(sql, Int::class.java)

    private fun JdbcEventStore.retry() = retryQuarantined(event.producer, event.eventId, now.plusSeconds(100))

    @Test
    fun conflictDoesNotBlockLaterEvent() {
        database { jdbc, tx ->
            val bus = receiver(jdbc, tx)
            val store = JdbcEventStore(jdbc, tx, bus, eventBusOf())
            val original = event.copy(json = "{}")
            assertEquals(Receipt.ACCEPTED, bus.receive(original, now))
            store.publish(event, now) {}
            store.publish(event.copy(eventId = "later", json = """{"key":2}"""), now.plusSeconds(1)) {}
            repeat(3) { store.relayNext(now.plusSeconds(2)) }
            assertEquals(1, jdbc.number("SELECT COUNT(*) FROM event_inbox WHERE event_id='later'"))
            assertEquals(1, jdbc.number("SELECT delivery_attempts FROM event_outbox WHERE event_id='later' AND delivered_at IS NOT NULL"))
            assertEquals(1, jdbc.number("SELECT delivery_attempts FROM event_outbox WHERE quarantine_reason='ID_CONFLICT'"))
            assertEquals(false, store.retry())
            assertEquals(Receipt.REPLAY, bus.receive(original, now))
            val sql = "SELECT delivery_attempts FROM event_outbox WHERE quarantine_reason='ID_CONFLICT' AND delivered_at IS NULL"
            assertEquals(2, jdbc.number("$sql AND JSON_EXTRACT(envelope_json,'$.key')=1"))
        }
    }

    @Test
    fun rollbackBackoffAndManualRecovery() {
        database { jdbc, tx ->
            val bus = receiver(jdbc, tx)
            var calls = 0
            val failing =
                object : CommandBus {
                    override fun <R> execute(command: Command<R>): R {
                        bus.execute(command)
                        calls++
                        throw TransientDataAccessResourceException("temporary")
                    }
                }
            val store = JdbcEventStore(jdbc, tx, failing, eventBusOf())
            store.publish(event, now) {}
            listOf(0L, 1L, 3L).forEachIndexed { index, seconds ->
                val due = now.plusSeconds(seconds)
                store.relayNext(due.minusNanos(1000))
                assertEquals(index, calls)
                store.relayNext(due)
                assertEquals(index + 1, calls)
                assertEquals(index + 1, jdbc.number("SELECT delivery_attempts FROM event_outbox WHERE delivered_at IS NULL"))
                assertEquals(0, jdbc.number("SELECT COUNT(*) FROM event_inbox"))
            }
            store.relayNext(now.plusSeconds(90))
            assertEquals(3, calls)
            assertEquals(3, jdbc.number("SELECT delivery_attempts FROM event_outbox WHERE quarantine_reason='RETRY_EXHAUSTED'"))
            val recovered = JdbcEventStore(jdbc, tx, bus, eventBusOf())
            assertEquals(true, recovered.retry())
            assertEquals(false, recovered.retry())
            assertEquals(1, jdbc.number("SELECT COUNT(*) FROM event_inbox"))
            assertEquals(Receipt.REPLAY, bus.receive(event, now))
            val sql = "SELECT delivery_attempts FROM event_outbox WHERE delivered_at IS NOT NULL AND quarantine_reason IS NULL"
            assertEquals(4, jdbc.number(sql))
        }
    }
}
