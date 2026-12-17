package stayready

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.mysql.MySQLContainer
import stayready.readiness.application.command.BatchQueue
import stayready.readiness.application.command.ExecuteBatchCommand
import stayready.readiness.application.command.ScheduleBatchCommand
import stayready.readiness.application.worker.BatchWorker
import stayready.readiness.infrastructure.BatchScheduler
import stayready.readiness.infrastructure.JdbcBatchQueue
import stayready.shared.cqrs.application.CommandBus
import java.time.Clock
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchPollingTests {
    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_BATCH_SCALE", matches = "1")
    fun comparePolling() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val source = SingleConnectionDataSource(mysql.jdbcUrl, mysql.username, mysql.password, true)
            try {
                compare(JdbcTemplate(source))
            } finally {
                source.destroy()
            }
        }
    }

    private fun compare(jdbc: JdbcTemplate) {
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(50),time_zone VARCHAR(50))")
        jdbc.execute("INSERT INTO property VALUES ('p1','Asia/Seoul'),('p2','UTC')")
        jdbc.execute(
            "CREATE TABLE scheduled_property_check(property_id VARCHAR(50),check_id VARCHAR(50),status VARCHAR(16)," +
                "updated_at INT, PRIMARY KEY(property_id,check_id),INDEX batch_pending(status,updated_at,property_id,check_id))",
        )
        val start = Instant.parse("2026-12-16T14:59:59Z")
        val clock = Mockito.mock(Clock::class.java)
        Mockito.`when`(clock.instant()).thenReturn(start)
        val actual = JdbcBatchQueue(jdbc)
        var queries = 0
        val queue =
            object : BatchQueue by actual {
                override fun pending(): List<ExecuteBatchCommand> {
                    queries++
                    return actual.pending().also { assertTrue(it.size <= 100) }
                }
            }
        val done = mutableSetOf<String>()
        val days = mutableMapOf<String, String>()
        val bus =
            Mockito.mock(CommandBus::class.java) { call ->
                when (val cmd = call.arguments.single()) {
                    is ExecuteBatchCommand -> {
                        assertTrue(done.add(cmd.checkId))
                        assertEquals(1, jdbc.update("DELETE FROM scheduled_property_check WHERE check_id=?", cmd.checkId))
                    }

                    is ScheduleBatchCommand -> {
                        assertEquals(null, days.put(cmd.propertyId, cmd.localDate.toString()))
                    }

                    else -> {
                        error("예상하지 않은 명령")
                    }
                }
                true
            }

        fun restart() = BatchScheduler(BatchWorker(queue, bus, clock), clock)
        var scheduler = restart()
        repeat(120) { scheduler.poll() }
        assertEquals(30, queries)
        scheduler.poll()
        jdbc.execute("SET cte_max_recursion_depth=1100")
        jdbc.execute(
            "INSERT INTO scheduled_property_check WITH RECURSIVE ids(n) AS " +
                "(SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<1001) SELECT 'p1',n,'pending',n FROM ids",
        )
        val baseline =
            jdbc.queryForList(
                "SELECT check_id FROM scheduled_property_check WHERE status='pending' ORDER BY updated_at,property_id,check_id",
                String::class.java,
            )
        assertEquals(1001, baseline.size)
        val before = queries
        repeat(3) { scheduler.poll() }
        assertTrue(done.isEmpty())
        scheduler.poll()
        assertEquals(100, done.size)
        scheduler = restart()
        repeat(10) { scheduler.poll() }
        assertEquals(baseline, done.toList())
        assertEquals(11, queries - before)
        Mockito.`when`(clock.instant()).thenReturn(start.plusSeconds(1))
        repeat(2) { scheduler.schedule() }
        assertEquals(mapOf("p1" to "2026-12-17", "p2" to "2026-12-16"), days)
        println("유휴 60초 조회 120→30, 적체 1001건 조회 1→11, 최초 대기 500→2000ms, 마지막 완료 500→7000ms (가상 주기, 처리 비용 제외)")
    }
}
