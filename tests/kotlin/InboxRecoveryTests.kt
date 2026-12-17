package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.dao.CannotAcquireLockException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import stayready.delivery.domain.Receipt
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.sql.Timestamp
import java.time.Instant
import kotlin.test.assertEquals

class InboxRecoveryTests {
    private val now = Instant.parse("2026-12-16T06:00:00Z")
    private val target = Subscriber.READINESS
    private val event = Envelope("pms", "a", "p", "AssignmentChanged", """{"sourceId":"a","sourceVersion":1}""")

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
                jdbc.execute("CREATE TABLE effects (id VARCHAR(128))")
                test(jdbc, tx)
            }
        }
    }

    private fun JdbcTemplate.number(sql: String) = queryForObject(sql, Int::class.java)

    @Test
    fun receiptDeadlockAllowsImmediateReselection() {
        database { jdbc, tx ->
            val bus = receiver(jdbc, tx)
            assertEquals(Receipt.ACCEPTED, bus.receive(event, now))
            val blocked =
                object : JdbcTemplate(requireNotNull(jdbc.dataSource)) {
                    override fun update(
                        sql: String,
                        vararg args: Any?,
                    ): Int {
                        if (sql.startsWith("INSERT INTO subscriber_receipt")) throw CannotAcquireLockException("receipt")
                        return super.update(sql, *args)
                    }
                }
            var calls = 0
            try {
                JdbcEventStore(blocked, tx, bus, eventBusOf()).consumeNext(target, now) { calls++ }
            } catch (failure: CannotAcquireLockException) {
                assertEquals("receipt", failure.message)
            }
            assertEquals(0, calls)
            assertEquals(0, jdbc.number("SELECT COUNT(*) FROM subscriber_receipt"))
            assertEquals(0, jdbc.number("SELECT COUNT(*) FROM subscriber_retry"))
            val store = JdbcEventStore(jdbc, tx, bus, eventBusOf())
            assertEquals(true, store.consumeNext(target, now) { calls++ })
            assertEquals(false, store.consumeNext(target, now) { calls++ })
            assertEquals(1, calls)
            assertEquals(1, jdbc.number("SELECT COUNT(*) FROM subscriber_receipt"))
        }
    }

    @Test
    fun isolatedRetriesSurviveRestart() {
        database { jdbc, tx ->
            val bus = receiver(jdbc, tx)

            fun restart() = JdbcEventStore(jdbc, tx, bus, eventBusOf())
            assertEquals(Receipt.ACCEPTED, bus.receive(event, now))
            assertEquals(Receipt.ACCEPTED, bus.receive(event.copy(eventId = "b", json = """{"sourceId":"b"}"""), now.plusMillis(1)))

            fun effect(e: Envelope) {
                jdbc.update("INSERT INTO effects VALUES (?)", e.eventId)
            }

            var attempts = 0
            val start = now.plusSeconds(1)

            fun failAt(time: Instant) {
                try {
                    restart().consumeNext(target, time) {
                        assertEquals("a", it.eventId)
                        effect(it)
                        attempts++
                        throw IllegalArgumentException("injected")
                    }
                } catch (failure: IllegalArgumentException) {
                    assertEquals("injected", failure.message)
                }
            }
            listOf(0L, 1L, 3L).forEachIndexed { index, offset ->
                val due = start.plusSeconds(offset)
                if (index > 0) failAt(due.minusNanos(1000))
                assertEquals(index, attempts)
                failAt(due)
                assertEquals(index + 1, attempts)
                assertEquals(index + 1, jdbc.number("SELECT attempts FROM subscriber_retry WHERE event_id='a'"))
                assertEquals(0, jdbc.number("SELECT COUNT(*) FROM subscriber_receipt WHERE subscriber='readiness' AND event_id='a'"))
                assertEquals(if (index == 0) 0 else 1, jdbc.number("SELECT COUNT(*) FROM effects WHERE id='a'"))
                if (index == 0) {
                    assertEquals(true, restart().consumeNext(target, start, ::effect))
                    repeat(2) { assertEquals(true, restart().consumeNext(Subscriber.ROOM_CHANGE, start, ::effect)) }
                    assertEquals(2, jdbc.number("SELECT COUNT(*) FROM effects WHERE id='b'"))
                }
            }
            val later = start.plusSeconds(100)
            assertEquals(false, restart().consumeNext(target, later, ::effect))
            val release = "DELETE FROM subscriber_retry WHERE subscriber=? AND producer=? AND event_id=? AND quarantined_at=?"

            fun releaseAt(time: Instant) = jdbc.update(release, target.id, event.producer, event.eventId, Timestamp.from(time))
            assertEquals(0, releaseAt(start))
            assertEquals(1, releaseAt(start.plusSeconds(3)))
            assertEquals(true, restart().consumeNext(target, later, ::effect))
            assertEquals(false, restart().consumeNext(target, later, ::effect))
            assertEquals(2, jdbc.number("SELECT COUNT(*) FROM effects WHERE id='a'"))
            assertEquals(4, jdbc.number("SELECT COUNT(*) FROM subscriber_receipt"))
        }
    }

    @Test
    fun olderWebhookCannotReplaceRecoveredVersion() {
        database { jdbc, tx ->
            jdbc.execute("CREATE TABLE property (property_id VARCHAR(128), time_zone VARCHAR(128))")
            jdbc.update("INSERT INTO property VALUES ('p','Asia/Seoul')")
            val bus = receiver(jdbc, tx)
            val store = JdbcEventStore(jdbc, tx, bus, eventBusOf())
            assertEquals(Receipt.ACCEPTED, bus.receive(event, now))
            val old = store.pending(target, now).single()
            try {
                store.consume(target, old, now) { throw IllegalArgumentException("injected") }
            } catch (failure: IllegalArgumentException) {
                assertEquals("injected", failure.message)
            }
            assertEquals(1, jdbc.number("SELECT attempts FROM subscriber_retry WHERE event_id='a'"))
            assertEquals(false, store.consume(target, old, now) { error("early") })
            val latest = event.copy(eventId = "new", json = """{"sourceId":"a","sourceVersion":2}""")
            assertEquals(Receipt.ACCEPTED, bus.receive(latest, now))
            val newer = store.pending(target, now).single()
            assertEquals(true, store.consume(target, newer, now) { jdbc.update("INSERT INTO effects VALUES ('new')") })
            assertEquals(true, store.consume(target, old, now.plusSeconds(1)) { error("obsolete") })
            assertEquals(0, jdbc.number("SELECT COUNT(*) FROM subscriber_retry"))
            assertEquals(1, jdbc.number("SELECT COUNT(*) FROM effects WHERE id='new'"))
            assertEquals(2, jdbc.number("SELECT COUNT(*) FROM subscriber_receipt"))
        }
    }

    @Test
    fun metricsTrackUnresolvedWork() {
        val sql = requireNotNull(javaClass.getResource("/workflow-metrics.sql")) { "workflow-metrics.sql 필요" }.readText()
        database { jdbc, tx ->
            val store = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
            val fields = listOf("pending", "oldest_seconds", "failures", "retrying", "quarantined")
            val idle = listOf(0, 0, 0, 0, 0)

            fun observe(
                seconds: Long,
                outbox: List<Int> = idle,
                readiness: List<Int> = idle,
                change: List<Int> = idle,
            ) {
                val rows =
                    tx.snapshot {
                        val at = Timestamp.from(now.plusSeconds(seconds))
                        jdbc.queryForList(sql.replace("@observed_at", "?"), at, at)
                    }
                assertEquals(3, rows.size)
                val expected = mapOf("outbox/all" to outbox, "inbox/readiness" to readiness, "inbox/room-change" to change)
                val actual =
                    rows.associate { row ->
                        assertEquals((fields + listOf("job", "subscriber")).toSet(), row.keys.toSet())
                        "${row["job"]}/${row["subscriber"]}" to fields.map { (row.getValue(it) as Number).toInt() }
                    }
                assertEquals(expected, actual)
            }

            observe(0)
            val internal = Envelope("readiness", "private-id", "p", "ReadinessCheckCompleted", """{"key":1}""")
            store.publish(internal, now) {}
            store.publish(internal.copy(eventId = "second"), now.plusSeconds(4)) {}
            observe(10, outbox = listOf(2, 10, 0, 0, 0))
            jdbc.update("UPDATE event_outbox SET delivery_attempts=2 WHERE event_id='second'")
            jdbc.update("UPDATE event_outbox SET delivery_attempts=3, quarantine_reason='RETRY_EXHAUSTED' WHERE event_id='private-id'")
            observe(12, outbox = listOf(2, 12, 5, 1, 1))
            assertEquals(true, store.relayNext(now.plusSeconds(13)))
            observe(14, outbox = listOf(1, 14, 3, 0, 1), change = listOf(1, 1, 0, 0, 0))
            assertEquals(true, store.retryQuarantined(internal.producer, internal.eventId, now.plusSeconds(15)))
            repeat(2) { assertEquals(true, store.consumeNext(Subscriber.ROOM_CHANGE, now.plusSeconds(16)) {}) }
            observe(17)
            assertEquals(Receipt.ACCEPTED, receiver(jdbc, tx).receive(event, now.plusSeconds(18)))
            assertEquals(true, store.consumeNext(Subscriber.ROOM_CHANGE, now.plusSeconds(19)) {})
            listOf(20L, 21L, 23L).forEachIndexed { i, offset ->
                kotlin.test.assertFailsWith<IllegalStateException> {
                    store.consumeNext(target, now.plusSeconds(offset)) { error("mock-private-payload") }
                }
                val isolated = if (i == 2) 1 else 0
                observe(offset, readiness = listOf(1, offset.toInt() - 18, i + 1, 1 - isolated, isolated))
            }
            jdbc.update("DELETE FROM subscriber_retry WHERE subscriber='readiness' AND event_id='a'")
            assertEquals(true, store.consumeNext(target, now.plusSeconds(24)) {})
            observe(25)
        }
    }
}
