package stayready

import com.sun.management.ThreadMXBean
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile
import stayready.readiness.infrastructure.JdbcDailyArrivals
import java.lang.management.ManagementFactory
import java.time.Instant
import java.time.LocalDate

@EnabledIfEnvironmentVariable(named = "RUN_ARRIVAL_SCALE", matches = "1")
class ArrivalScaleTests {
    private class Probe(
        source: SingleConnectionDataSource,
    ) : JdbcTemplate(source) {
        var legacy = false
        var rows = 0
        lateinit var statement: String
        lateinit var params: Array<out Any?>

        override fun query(
            sql: String,
            rch: RowCallbackHandler,
            vararg args: Any?,
        ) {
            statement =
                if (legacy) {
                    sql.substringBefore("FROM (SELECT property_id,") +
                        "FROM arrival a LEFT JOIN readiness_check " +
                        sql.substringAfter("LEFT JOIN readiness_check ").substringBefore("ORDER BY a.check_in_at") +
                        "WHERE a.property_id=? AND a.check_in_date=? AND a.reservation_status='confirmed' AND a.readiness<>'excluded' " +
                        "ORDER BY a.check_in_at,a.reservation_id"
                } else {
                    sql
                }
            params = if (legacy) arrayOf(args[0], args[1]) else args
            super.query(
                statement,
                RowCallbackHandler {
                    rows++
                    rch.processRow(it)
                },
                *params,
            )
        }
    }

    @Test
    fun firstPageOfOneHundredThousand() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.withCopyFileToContainer(MountableFile.forHostPath("../database/schema.sql"), "/docker-entrypoint-initdb.d/01-schema.sql")
            mysql.start()
            val source = SingleConnectionDataSource(mysql.jdbcUrl, mysql.username, mysql.password, true)
            try {
                compare(Probe(source))
            } finally {
                source.destroy()
            }
        }
    }

    private fun compare(jdbc: Probe) {
        jdbc.execute("ALTER TABLE arrival DROP INDEX arrival_by_time")
        jdbc.execute("INSERT INTO property VALUES ('p1','Seoul','Asia/Seoul')")
        jdbc.execute("SET cte_max_recursion_depth=100001")
        jdbc.execute(
            "INSERT INTO arrival(property_id,reservation_id,reservation_version,assignment_version," +
                "room_id,required_room_grade,check_in_at,check_in_date,check_out_date,reservation_status,readiness,priority) " +
                "WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM ids WHERE n<100000) " +
                "SELECT 'p1',CONCAT('Z-',n),1,1,CONCAT('room-',n),'A','2026-12-16 07:00:00'," +
                "'2026-12-16','2026-12-18','confirmed','ready','normal' FROM ids",
        )
        val port = JdbcDailyArrivals(jdbc)
        val date = LocalDate.parse("2026-12-16")
        val now = Instant.parse("2026-12-16T06:00:00Z")
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        check(bean.isThreadAllocatedMemoryEnabled)

        fun read() =
            port
                .scan("p1", date, null, if (jdbc.legacy) 100001 else 51)
                .map { it.status(now) }
                .take(if (jdbc.legacy) 100000 else 51)
                .toList()
                .take(51)
        repeat(3) { read() }

        fun measure(legacy: Boolean): Long {
            jdbc.legacy = legacy
            jdbc.rows = 0
            val before = bean.currentThreadAllocatedBytes
            val result = read()
            val bytes = bean.currentThreadAllocatedBytes - before
            println("legacy=$legacy rows=${jdbc.rows} allocatedBytes=$bytes")
            println(jdbc.queryForList("EXPLAIN FORMAT=TREE " + jdbc.statement, String::class.java, *jdbc.params).single())
            assertEquals(if (legacy) 100000 else 51, jdbc.rows)
            assertEquals(51, result.size)
            return bytes
        }
        val full = measure(true)
        jdbc.execute("CREATE INDEX arrival_by_time ON arrival(property_id,check_in_date,reservation_status,check_in_at,reservation_id)")
        assertTrue(measure(false) in 1 until full)
    }
}
