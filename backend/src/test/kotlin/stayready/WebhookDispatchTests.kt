package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import stayready.delivery.application.query.ListPendingWebhooksQueryHandler
import stayready.delivery.domain.Receipt
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.readiness.application.command.RefreshSourceResult
import stayready.readiness.application.event.ArrivalSourceEventHandler
import stayready.readiness.application.event.CancellationDetectedEvent
import stayready.readiness.application.event.ExternalFactEvent
import stayready.readiness.application.worker.WebhookDeliveryWorker
import stayready.readiness.infrastructure.JdbcImpactedArrivals
import stayready.readiness.infrastructure.PmsAdapterImpl
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.http.infrastructure.HttpServiceClient
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.application.HousekeepingRecord
import stayready.shared.integration.application.HousekeepingSource
import stayready.shared.integration.infrastructure.HttpGrantSource
import stayready.shared.integration.infrastructure.HttpNoticeSource
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebhookDispatchTests {
    private val now = Instant.parse("2026-12-15T16:00:00Z")

    private fun tables(jdbc: JdbcTemplate) {
        jdbc.execute(java.io.File("../contracts/events/inbox-retry.sql").readText())
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10) PRIMARY KEY,time_zone VARCHAR(64))")
        jdbc.update("INSERT INTO property VALUES ('p','Asia/Seoul'),('other','Asia/Seoul')")
        jdbc.execute(
            "CREATE TABLE event_inbox (producer VARCHAR(64),event_id VARCHAR(64),property_id VARCHAR(10),event_type VARCHAR(64)," +
                "envelope_json JSON,received_at DATETIME(6),PRIMARY KEY(producer,event_id))",
        )
        jdbc.execute(
            "CREATE TABLE subscriber_receipt(subscriber VARCHAR(64),producer VARCHAR(64),event_id VARCHAR(64)," +
                "processed_at DATETIME(6),PRIMARY KEY(subscriber,producer,event_id))",
        )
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
        jdbc.execute("CREATE INDEX readiness_pending ON readiness_check(status,requested_at,check_id)")
        jdbc.execute("ALTER TABLE arrival ADD room_id VARCHAR(10), ADD check_in_date DATE")
        for ((property, id, room, day, status) in listOf(
            listOf("p", "A", "101", "16", "confirmed"),
            listOf("p", "B", "101", "16", "confirmed"),
            listOf("p", "C", "102", "16", "confirmed"),
            listOf("p", "D", "101", "17", "confirmed"),
            listOf("p", "E", "101", "16", "cancelled"),
            listOf("other", "A", "101", "16", "confirmed"),
        )) {
            jdbc.update("INSERT INTO arrival VALUES (?,?,0,12,7,?,'ready','normal',NULL,0,?,?)", property, id, status, room, "2026-12-$day")
        }
    }

    private fun event(
        id: String,
        version: Long?,
        producer: String = "housekeeping",
        type: String = "RoomConditionChanged",
    ): Envelope {
        val source =
            when (producer) {
                "housekeeping" -> "101"
                "pms" -> "A"
                else -> "g"
            }
        val body = """{"sourceId":"$source","sourceVersion":$version,"data":{"reservationId":"A","reservationVersion":13,"roomId":"101"}}"""
        return Envelope(producer, id, "p", type, body)
    }

    @Test
    fun tc14And39And40() {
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
                tables(jdbc)
                HttpServiceClient(MockEnvironment(), JsonMapper()).use { client ->
                    exercise(jdbc, tx, client)
                    sourceConcurrency(jdbc, tx)
                }
            }
        }
    }

    private fun sourceConcurrency(
        jdbc: JdbcTemplate,
        tx: Transactions,
    ) {
        val inbox = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
        val other = event("other-room", 100)
        for (item in listOf(event("newer", 101), event("older", 100), other.copy(json = other.json.replace("101", "102")))) {
            assertEquals(Receipt.ACCEPTED, receiver(jdbc, tx).receive(item, now))
        }
        val events = inbox.pending(Subscriber.READINESS, now).associateBy { it.eventId }
        Executors.newSingleThreadExecutor().use { pool ->
            val consumed =
                inbox.consume(Subscriber.READINESS, events.getValue("newer"), now) {
                    pool
                        .submit {
                            assertFalse(inbox.consume(Subscriber.READINESS, events.getValue("older"), now) { error("concurrent") })
                            var applied = false
                            assertTrue(inbox.consume(Subscriber.READINESS, events.getValue("other-room"), now) { applied = true })
                            assertTrue(applied)
                        }.get(5, TimeUnit.SECONDS)
                }
            assertTrue(consumed)
            pool
                .submit {
                    assertTrue(inbox.consume(Subscriber.READINESS, events.getValue("older"), now) { error("obsolete") })
                }.get(5, TimeUnit.SECONDS)
        }
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        tx: Transactions,
        client: HttpServiceClient,
    ) {
        var available = false
        val current = HousekeepingRecord("p", "101", true, true, false, "staff", now, 11)
        val housekeeping =
            HousekeepingSource { property, room ->
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                assertEquals("p", property)
                assertEquals("101", room)
                if (available) current else null
            }
        val mapper = JsonMapper()
        val inbox = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())

        val cancellations = mutableListOf<CancellationDetectedEvent>()

        fun worker(
            time: Instant = now,
            observe: (ExternalFactEvent) -> Unit = {},
        ) = WebhookDeliveryWorker(
            JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf()),
            queryBusOf(ListPendingWebhooksQueryHandler(inbox)),
            eventBusOf(
                object : EventHandler<ExternalFactEvent> {
                    override fun handle(event: ExternalFactEvent) = observe(event)
                },
                object : EventHandler<CancellationDetectedEvent> {
                    override fun handle(event: CancellationDetectedEvent) {
                        cancellations.add(event)
                    }
                },
                ArrivalSourceEventHandler(
                    ReadinessFixture(jdbc, tx, eventBusOf()).starter(Clock.fixed(now, ZoneOffset.UTC)),
                    JdbcImpactedArrivals(jdbc),
                ),
            ),
            Clock.fixed(time, ZoneOffset.UTC),
            mapper,
            PmsAdapterImpl(client, mapper),
            housekeeping,
            HttpGrantSource(client, mapper, GrantPageSize()),
            HttpNoticeSource(client, mapper),
        )

        fun targets() =
            jdbc
                .queryForList(
                    "SELECT CONCAT(property_id,reservation_id) FROM readiness_check WHERE trigger_kind='event' AND status='pending' ORDER BY 1",
                    String::class.java,
                ).requireNoNulls()
        val first = event("same", 10)
        assertEquals(Receipt.ACCEPTED, receiver(jdbc, tx).receive(first, now))
        val dispatch = worker()
        val pending = inbox.pending(Subscriber.READINESS, now).single()
        Executors.newFixedThreadPool(2).use { pool ->
            val gate = CyclicBarrier(2)
            val runs =
                List(2) {
                    pool.submit<Boolean> {
                        gate.await(5, TimeUnit.SECONDS)
                        dispatch.readinessNext()
                    }
                }
            assertEquals(1, runs.count { it.get(10, TimeUnit.SECONDS) })
        }
        assertEquals(listOf("pA", "pB"), targets())
        assertEquals(Receipt.REPLAY, receiver(jdbc, tx).receive(first, now))
        assertFalse(inbox.consume(Subscriber.READINESS, pending, now) { error("duplicate") })
        assertFalse(worker().readinessNext())
        assertFailsWith<IllegalStateException> {
            worker {
                jdbc.update("UPDATE arrival SET room_id=NULL")
                error("interrupted")
            }.changeNext()
        }
        assertFalse(worker { error("early") }.changeNext())
        assertTrue(worker(now.plusSeconds(1)) { assertEquals("same", it.event.eventId) }.changeNext())
        assertFalse(worker { error("duplicate") }.changeNext())
        receiver(jdbc, tx).receive(event("old", 9), now)
        assertTrue(dispatch.readinessNext())
        assertTrue(worker { error("stale") }.changeNext())
        assertEquals(listOf("pA", "pB"), targets())
        receiver(jdbc, tx).receive(event("missing", null), now)
        assertFalse(dispatch.readinessNext())
        receiver(jdbc, tx).receive(event("same", 1, "pms", "ReservationChanged"), now)
        assertTrue(dispatch.readinessNext())
        assertEquals(listOf("pA", "pA", "pB"), targets())
        assertTrue(worker { assertEquals("pms", it.event.producer) }.changeNext())
        available = true
        assertTrue(worker().readinessNext())
        assertTrue(worker { assertEquals(RefreshSourceResult.Room(current), it.refresh) }.changeNext())
        assertEquals(listOf("pA", "pA", "pA", "pB", "pB"), targets())
        assertEquals(8, jdbc.queryForObject("SELECT COUNT(*) FROM subscriber_receipt", Int::class.java))
        for ((producer, type) in listOf(
            "pms" to "ReservationCancelled",
            "pms" to "AssignmentChanged",
            "access" to "AccessGrantPrepared",
            "access" to "AccessGrantRevoked",
            "messaging" to "GuestNoticeDispatched",
        )) {
            receiver(jdbc, tx).receive(event(type, 2, producer, type), now)
            assertTrue(dispatch.readinessNext())
            if (type == "ReservationCancelled") {
                assertTrue(worker { error("cancelled event reached operations") }.changeNext())
                assertEquals(List(2) { CancellationDetectedEvent("p", "A", 13) }, cancellations)
            } else {
                assertTrue(worker { assertEquals(type, it.event.eventType) }.changeNext())
            }
        }
        assertEquals(9, targets().size)
    }
}
