package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Envelope
import stayready.delivery.application.Receipt
import stayready.delivery.application.Subscriber
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.platform.application.Transactions
import stayready.platform.infrastructure.MySqlConfiguration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EventStoreTests {
    @Test
    fun atomicPublicationAndIndependentConsumption() {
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
                val columns =
                    "producer VARCHAR(128),event_id VARCHAR(128),property_id " +
                        "VARCHAR(128),event_type VARCHAR(128),envelope_json JSON,"
                jdbc.execute("CREATE TABLE event_inbox (" + columns + "received_at DATETIME(6), PRIMARY KEY(producer,event_id))")
                jdbc
                    .execute(
                        "CREATE TABLE event_outbox (" + columns +
                            "created_at DATETIME(6),next_attempt_at DATETIME(6),delivered_at " +
                            "DATETIME(6),delivery_attempts INT DEFAULT 0,PRIMARY KEY(producer,event_id))",
                    )
                jdbc
                    .execute(
                        "CREATE TABLE subscriber_receipt (subscriber VARCHAR(128), " +
                            "producer VARCHAR(128),event_id VARCHAR(128),processed_at DATETIME(6),PRIMARY KEY(subscriber,producer,event_id))",
                    )
                jdbc.execute("CREATE TABLE effects (id VARCHAR(128))")
                val store = JdbcEventStore(jdbc, tx)
                val event = Envelope("readiness", "e", "p", "ReadinessCheckCompleted", """{"key":1}""")
                val now = Instant.parse("2026-12-16T06:00:00Z")

                fun count() = jdbc.queryForObject("SELECT COUNT(*) FROM effects", Int::class.java)

                fun effect(e: Envelope) {
                    jdbc.update("INSERT INTO effects VALUES (?)", e.eventId)
                }
                assertFailsWith<IllegalStateException> {
                    tx.write<Unit> {
                        store.publish(event, now) { effect(event) }
                        error("rollback")
                    }
                }
                assertEquals(0, count())
                assertEquals(false, store.relayNext(now))
                store.publish(event, now) { effect(event) }
                assertEquals(true, store.relayNext(now))
                assertEquals(false, store.relayNext(now))
                assertEquals(Receipt.REPLAY, store.receive(event.copy(json = """{ "key" : 1 }"""), now))
                assertEquals(Receipt.CONFLICT, store.receive(event.copy(json = """{"key":2}"""), now))
                assertEquals(true, store.consumeNext(Subscriber.ROOM_CHANGE, now, ::effect))
                assertEquals(Receipt.ACCEPTED, store.receive(event.copy(producer = "pms", eventType = "AssignmentChanged"), now))
                assertEquals(true, store.consumeNext(Subscriber.READINESS, now, ::effect))
                assertFailsWith<IllegalStateException> {
                    store.consumeNext(Subscriber.ROOM_CHANGE, now) {
                        effect(it)
                        error("interrupted")
                    }
                }
                assertEquals(3, count())
                val resumed = JdbcEventStore(jdbc, tx)
                assertEquals(false, resumed.consumeNext(Subscriber.READINESS, now, ::effect))
                assertEquals(true, resumed.consumeNext(Subscriber.ROOM_CHANGE, now, ::effect))
                assertEquals(false, resumed.consumeNext(Subscriber.ROOM_CHANGE, now, ::effect))
                assertEquals(4, count())
            }
        }
    }
}
