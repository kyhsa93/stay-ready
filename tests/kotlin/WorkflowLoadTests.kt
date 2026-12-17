package stayready

import com.zaxxer.hikari.HikariDataSource
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.env.MockEnvironment
import org.testcontainers.mysql.MySQLContainer
import stayready.delivery.application.EventStore
import stayready.delivery.infrastructure.JdbcEventStore
import stayready.readiness.application.worker.BatchWorker
import stayready.readiness.infrastructure.BatchScheduler
import stayready.reporting.application.worker.WorkflowWorker
import stayready.reporting.infrastructure.VirtualWorkflowTasks
import stayready.reporting.infrastructure.WorkflowScheduler
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.persistence.infrastructure.MySqlConfiguration
import stayready.shared.transaction.application.Transactions
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorkflowLoadTests {
    private val now = Instant.parse("2026-12-16T06:00:00Z")

    private inline fun <reified T : Any> mock(): T = Mockito.mock(T::class.java)

    private fun worker(
        events: EventStore,
        tasks: VirtualWorkflowTasks,
    ) = WorkflowWorker(
        events,
        Clock.fixed(now, ZoneOffset.UTC),
        mock(),
        mock(),
        Mockito.mock(CommandBus::class.java) { false },
        mock(),
        mock(),
        mock(),
        mock(),
        mock(),
        tasks,
    )

    @Test
    fun batchDoesNotBlockPolling() {
        val events = mock<EventStore>()
        val batch = mock<BatchWorker>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val progress = CountDownLatch(3)
        Mockito
            .doAnswer {
                entered.countDown()
                release.await(8, TimeUnit.SECONDS)
                null
            }.`when`(batch)
            .runPending()
        Mockito.`when`(events.relayNext(now)).thenAnswer {
            if (entered.count == 0L && release.count > 0L) progress.countDown()
            false
        }
        val tasks = VirtualWorkflowTasks()
        tasks.use {
            AnnotationConfigApplicationContext().use { app ->
                app.environment = MockEnvironment().withProperty("MYSQL_HOST", "localhost").withProperty("E2E_URLS", "{}")
                app.beanFactory.registerSingleton("worker", worker(events, tasks))
                app.beanFactory.registerSingleton("batch", batch)
                app.beanFactory.registerSingleton("clock", Clock.fixed(now, ZoneOffset.UTC))
                app.register(BatchScheduler::class.java, WorkflowScheduler::class.java)
                app.refresh()
                try {
                    assertTrue(entered.await(5, TimeUnit.SECONDS))
                    assertTrue(progress.await(2, TimeUnit.SECONDS), "배치 대기 중 릴레이 진행 필요")
                } finally {
                    release.countDown()
                }
            }
        }
        assertFailsWith<RejectedExecutionException> { tasks.execute {} }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_WORKFLOW_LOAD", matches = "1")
    fun relayThousand() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            AnnotationConfigApplicationContext().use { app ->
                app.environment =
                    MockEnvironment()
                        .withProperty("MYSQL_HOST", mysql.host)
                        .withProperty("MYSQL_PORT", mysql.firstMappedPort.toString())
                        .withProperty("MYSQL_DATABASE", mysql.databaseName)
                        .withProperty("MYSQL_USER", mysql.username)
                        .withProperty("MYSQL_PWD", mysql.password)
                app.register(MySqlConfiguration::class.java)
                app.refresh()
                val jdbc = app.getBean(JdbcTemplate::class.java)
                val tx = app.getBean(Transactions::class.java)
                eventTables(jdbc)
                jdbc.execute(
                    "INSERT INTO event_outbox (producer,event_id,property_id,event_type,envelope_json,created_at,next_attempt_at) " +
                        "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<1000) " +
                        "SELECT 'readiness',LPAD(n,4,'0'),'p','ReadinessCheckCompleted',JSON_OBJECT('version',n)," +
                        "'2026-12-16 06:00:00','2026-12-16 06:00:00' FROM ids",
                )
                val store = JdbcEventStore(jdbc, tx, receiver(jdbc, tx), eventBusOf())
                measure(store, app.getBean(HikariDataSource::class.java))
                val once = "SELECT COUNT(*) FROM event_outbox WHERE delivery_attempts=1 AND delivered_at IS NOT NULL"
                assertEquals(1000, jdbc.queryForObject(once, Int::class.java))
                val valid = "SELECT COUNT(*) FROM event_inbox WHERE JSON_EXTRACT(envelope_json,'$.version')=CAST(event_id AS UNSIGNED)"
                assertEquals(1000, jdbc.queryForObject(valid, Int::class.java))
            }
        }
    }

    private fun measure(
        store: JdbcEventStore,
        pool: HikariDataSource,
    ) {
        val arrivals = ConcurrentLinkedQueue<Long>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val events = mock<EventStore>()
        Mockito.`when`(events.relayNext(now)).thenAnswer {
            val start = System.nanoTime()
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                store.relayNext(now).also { if (it) arrivals.add(start) }
            } finally {
                active.decrementAndGet()
            }
        }
        var connections = 0
        VirtualWorkflowTasks().use { tasks ->
            AnnotationConfigApplicationContext().use { app ->
                app.environment = MockEnvironment().withProperty("MYSQL_HOST", "localhost").withProperty("E2E_URLS", "{}")
                app.beanFactory.registerSingleton("worker", worker(events, tasks))
                app.beanFactory.registerSingleton("batch", mock<BatchWorker>())
                app.beanFactory.registerSingleton("clock", Clock.fixed(now, ZoneOffset.UTC))
                app.register(BatchScheduler::class.java, WorkflowScheduler::class.java)
                val start = System.nanoTime()
                app.refresh()
                while (arrivals.size < 1000 && System.nanoTime() - start < 240_000_000_000L) {
                    connections = maxOf(connections, pool.hikariPoolMXBean.activeConnections)
                    Thread.sleep(2)
                }
                val seconds = (System.nanoTime() - start) / 1e9
                assertEquals(1000, arrivals.size)
                val p95 = (arrivals.sorted()[949] - start) / 1e6
                println("relay/s=${1000 / seconds} waitP95Ms=$p95 dbPeak=$connections relayPeak=${peak.get()}")
            }
        }
        assertEquals(0, active.get())
        assertEquals(0, pool.hikariPoolMXBean.activeConnections)
        assertTrue(peak.get() in 1..(System.getenv("RELAY_CAP")?.toInt() ?: 1))
    }
}
