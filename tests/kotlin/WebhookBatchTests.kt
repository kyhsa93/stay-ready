package stayready

import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.Subscriber
import stayready.delivery.application.query.ListPendingWebhooksQueryHandler
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.readiness.application.event.ExternalFactEvent
import stayready.readiness.application.worker.WebhookDeliveryWorker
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebhookBatchTests {
    private class Probe(
        source: javax.sql.DataSource,
    ) : JdbcTemplate(source) {
        val sizes = java.util.concurrent.ConcurrentLinkedQueue<Int>()

        override fun <T> query(
            sql: String,
            rowMapper: org.springframework.jdbc.core.RowMapper<T>,
            vararg args: Any?,
        ): List<T> {
            val result = super.query(sql, rowMapper, *args)
            if (sql.contains("FROM event_inbox i") && sql.contains("ORDER BY")) sizes.add(result.size)
            return result
        }
    }

    @Test
    fun backlog() {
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
                val jdbc = Probe(requireNotNull(context.getBean(JdbcTemplate::class.java).dataSource))
                val tx = context.getBean(Transactions::class.java)
                eventTables(jdbc)
                jdbc.execute("CREATE TABLE property(property_id VARCHAR(10) PRIMARY KEY,time_zone VARCHAR(64))")
                jdbc.update("INSERT INTO property VALUES ('p','Asia/Seoul')")
                jdbc.execute("CREATE TABLE effects(id VARCHAR(64))")
                jdbc.execute(
                    "INSERT INTO event_inbox WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<1000) " +
                        "SELECT 'housekeeping',LPAD(n,4,'0'),'p','RoomConditionChanged'," +
                        "JSON_OBJECT('sourceId',CAST(n AS CHAR),'sourceVersion',NULL,'data',JSON_OBJECT()),NOW(6) FROM ids",
                )
                HttpServiceClient(MockEnvironment(), JsonMapper()).use { client ->
                    exercise(jdbc, tx, client)
                }
            }
        }
    }

    private fun exercise(
        jdbc: Probe,
        tx: Transactions,
        client: HttpServiceClient,
    ) {
        val now = Instant.parse("2026-12-16T06:00:00Z")
        val mapper = JsonMapper()
        val housekeeping =
            HousekeepingSource { property, room ->
                if (room.toInt() <= 200) null else HousekeepingRecord(property, room, true, true, false, "staff", now, 11)
            }

        fun restart(): WebhookDeliveryWorker {
            val store = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
            return WebhookDeliveryWorker(
                store,
                queryBusOf(ListPendingWebhooksQueryHandler(store)),
                eventBusOf(
                    object : EventHandler<ExternalFactEvent> {
                        override fun handle(event: ExternalFactEvent) {
                            jdbc.update("INSERT INTO effects VALUES (?)", event.event.eventId)
                        }
                    },
                ),
                Clock.fixed(now, ZoneOffset.UTC),
                mapper,
                PmsAdapterImpl(client, mapper),
                housekeeping,
                HttpGrantSource(client, mapper, GrantPageSize()),
                HttpNoticeSource(client, mapper),
            )
        }

        val first = restart()
        assertTrue(first.changeNext())
        assertEquals("0201", jdbc.queryForObject("SELECT id FROM effects", String::class.java))
        val reads = jdbc.sizes.toList()
        println("pending queries=${reads.size} rows=${reads.sum()} max=${reads.max()}")
        jdbc.update(
            "INSERT INTO subscriber_receipt SELECT ?,producer,event_id,NOW(6) FROM event_inbox WHERE event_id>'0204'",
            Subscriber.ROOM_CHANGE.id,
        )
        Executors.newFixedThreadPool(2).use { executor ->
            val jobs = List(2) { executor.submit<Boolean> { restart().changeNext() } }
            jobs.forEach { it.get(20, TimeUnit.SECONDS) }
        }
        val resumed = restart()
        repeat(3) { resumed.changeNext() }
        assertEquals(listOf("0201", "0202", "0203", "0204"), jdbc.queryForList("SELECT id FROM effects ORDER BY id", String::class.java))
        assertEquals(800, jdbc.queryForObject("SELECT COUNT(*) FROM subscriber_receipt", Int::class.java))
        assertTrue(reads.max() <= 200 && reads.sum() < 1000, reads.toString())
    }
}
