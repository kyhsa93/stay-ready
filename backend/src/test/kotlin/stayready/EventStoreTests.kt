package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import stayready.delivery.application.command.ReceiveWebhookCommand
import stayready.delivery.application.command.ReceiveWebhookCommandHandler
import stayready.delivery.domain.Receipt
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.delivery.infrastructure.persistence.WebhookReceiptRepositoryImpl
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.io.File
import java.time.Instant
import java.util.concurrent.CompletableFuture
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal fun receiver(
    jdbc: JdbcTemplate,
    tx: Transactions,
) = commandBusOf(ReceiveWebhookCommandHandler(WebhookReceiptRepositoryImpl(jdbc), tx, eventBusOf()))

internal fun CommandBus.receive(
    event: Envelope,
    now: Instant,
) = execute(ReceiveWebhookCommand(event, now))

internal fun eventTables(jdbc: JdbcTemplate) {
    jdbc.execute(java.io.File("../contracts/events/inbox-retry.sql").readText())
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
    jdbc.execute(File("../contracts/events/outbox-quarantine.sql").readText())
    jdbc
        .execute(
            "CREATE TABLE subscriber_receipt (subscriber VARCHAR(128), " +
                "producer VARCHAR(128),event_id VARCHAR(128),processed_at DATETIME(6),PRIMARY KEY(subscriber,producer,event_id))",
        )
}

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
                eventTables(jdbc)
                jdbc.execute("CREATE TABLE effects (id VARCHAR(128))")
                val store = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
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
                val handler = receiver(jdbc, tx)
                val racing = event.copy(eventId = "race", json = """{"a":1,"b":2}""")
                val contenders = List(6) { CompletableFuture.supplyAsync { handler.receive(racing, now) } }.map { it.join() }
                assertEquals(1, contenders.count { it == Receipt.ACCEPTED })
                assertEquals(5, contenders.count { it == Receipt.REPLAY })
                assertEquals(Receipt.REPLAY, handler.receive(racing.copy(json = """{"b":2,"a":1}"""), now.plusSeconds(1)))
                assertEquals(Receipt.CONFLICT, handler.receive(racing.copy(propertyId = "other"), now))
                assertEquals(Receipt.CONFLICT, handler.receive(racing.copy(eventType = "other"), now))
                store.publish(racing.copy(json = "{}"), now) {}
                assertEquals(false, store.relayNext(now))
                assertEquals(1, jdbc.queryForObject("SELECT delivery_attempts FROM event_outbox WHERE event_id='race'", Int::class.java))
                jdbc.update("DELETE FROM event_outbox WHERE event_id='race'")
                jdbc.update("DELETE FROM event_inbox WHERE event_id='race'")
                assertEquals(false, store.relayNext(now))
                store.publish(event, now) { effect(event) }
                assertEquals(true, store.relayNext(now))
                assertEquals(false, store.relayNext(now))
                assertEquals(Receipt.REPLAY, receiver(jdbc, tx).receive(event.copy(json = """{ "key" : 1 }"""), now))
                assertEquals(Receipt.CONFLICT, receiver(jdbc, tx).receive(event.copy(json = """{"key":2}"""), now))
                assertEquals(true, store.consumeNext(Subscriber.ROOM_CHANGE, now, ::effect))
                assertEquals(
                    Receipt.ACCEPTED,
                    receiver(jdbc, tx).receive(event.copy(producer = "pms", eventType = "AssignmentChanged"), now),
                )
                assertEquals(true, store.consumeNext(Subscriber.READINESS, now, ::effect))
                assertFailsWith<IllegalStateException> {
                    store.consumeNext(Subscriber.ROOM_CHANGE, now) {
                        effect(it)
                        error("interrupted")
                    }
                }
                assertEquals(3, count())
                val resumed = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
                assertEquals(false, resumed.consumeNext(Subscriber.READINESS, now, ::effect))
                assertEquals(false, resumed.consumeNext(Subscriber.ROOM_CHANGE, now, ::effect))
                assertEquals(true, resumed.consumeNext(Subscriber.ROOM_CHANGE, now.plusSeconds(1), ::effect))
                assertEquals(false, resumed.consumeNext(Subscriber.ROOM_CHANGE, now, ::effect))
                assertEquals(4, count())
            }
        }
    }
}
