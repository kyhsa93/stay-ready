package stayready

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.testcontainers.mysql.MySQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MvcVirtualThreadTests {
    @EnableScheduling
    class Probe :
        WebMvcConfigurer,
        HandlerInterceptor {
        val requests = ConcurrentLinkedQueue<Boolean>()
        val ticks = Semaphore(0)

        @Scheduled(fixedDelay = 50)
        fun tick() = ticks.release()

        override fun addInterceptors(registry: InterceptorRegistry) {
            registry.addInterceptor(this).addPathPatterns("/api/v1/properties/p1/arrivals/*")
        }

        override fun preHandle(
            request: HttpServletRequest,
            response: HttpServletResponse,
            handler: Any,
        ): Boolean {
            requests.add(Thread.currentThread().isVirtual)
            return true
        }
    }

    private val now = Instant.parse("2026-12-16T06:30:00Z")

    private fun seed(jdbc: JdbcTemplate) {
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10), time_zone VARCHAR(128))")
        jdbc.update("INSERT INTO property VALUES ('p1','Asia/Seoul')")
        jdbc.execute(
            "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_in_date DATE,check_in_at DATETIME(6)," +
                "room_id VARCHAR(10),reservation_status VARCHAR(20),readiness VARCHAR(20),priority VARCHAR(20),last_checked_at DATETIME(6))",
        )
        jdbc.execute(
            "CREATE TABLE readiness_check(property_id VARCHAR(10),reservation_id VARCHAR(10),check_id VARCHAR(10) PRIMARY KEY," +
                "generation BIGINT,status VARCHAR(20))",
        )
        jdbc.execute(
            "CREATE TABLE condition_observation(check_id VARCHAR(10),condition_kind VARCHAR(30),status VARCHAR(20)," +
                "reason_code VARCHAR(40),observed_at DATETIME(6),last_confirmed_at DATETIME(6), evidence_json JSON)",
        )
        jdbc.execute(
            "CREATE TABLE change_case(property_id VARCHAR(10),reservation_id VARCHAR(10),change_id VARCHAR(10)," +
                "stage VARCHAR(20),blocked_reason VARCHAR(40),created_at DATETIME(6))",
        )
        jdbc.execute("ALTER TABLE arrival ADD reservation_version BIGINT")
        jdbc
            .update(
                "INSERT INTO arrival VALUES ('p1','A','2026-12-16','2026-12-16 07:00:00','1203','confirmed','ready','normal',?,12)",
                now,
            )
        jdbc.update("INSERT INTO readiness_check VALUES ('p1','A','fresh',1,'completed')")
        for (kind in listOf("reservation", "assignment", "housekeeping", "access", "notice")) {
            jdbc.update("INSERT INTO condition_observation VALUES ('fresh',?,'met',NULL,?,?,NULL)", kind, now, now)
        }
    }

    private data class Run(
        val results: List<JsonNode>,
        val threads: List<Boolean>,
        val keepAlive: String?,
    )

    private fun runServer(
        mysql: MySQLContainer,
        baseline: Boolean,
    ): Run {
        val args =
            mutableListOf(
                "--server.port=0",
                "--E2E_CLOCK=$now",
                """--E2E_TOKENS={"operator":"a"}""",
                "--MYSQL_HOST=" + mysql.host,
                "--MYSQL_PORT=" + mysql.firstMappedPort,
                "--MYSQL_DATABASE=" + mysql.databaseName,
                "--MYSQL_USER=" + mysql.username,
                "--MYSQL_PWD=" + mysql.password,
            )
        if (baseline) args.add("--spring.threads.virtual.enabled=false")
        val app = SpringApplicationBuilder(StayReadyApplication::class.java, Probe::class.java).run(*args.toTypedArray())
        val probe = app.getBean(Probe::class.java)
        val results =
            app.use {
                val jdbc = app.getBean(JdbcTemplate::class.java)
                if (baseline) seed(jdbc)
                val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                val responses =
                    HttpClient.newHttpClient().use { client ->
                        fun get(
                            id: String,
                            status: Int,
                        ): JsonNode {
                            val uri = URI.create("http://127.0.0.1:$port/api/v1/properties/p1/arrivals/$id")
                            val request =
                                HttpRequest
                                    .newBuilder(uri)
                                    .header("Authorization", "Bearer a")
                                    .GET()
                                    .build()
                            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
                            assertEquals(status, response.statusCode(), response.body())
                            return JsonMapper().readTree(response.body())
                        }
                        listOf(get("A", 200), get("missing", 404))
                    }
                assertEquals("ready", responses.first()["readiness"].asString())
                assertEquals("resource-not-found", responses.last()["code"].asString())
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM readiness_check", Int::class.java))
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM change_case", Int::class.java))
                probe.ticks.drainPermits()
                assertTrue(probe.ticks.tryAcquire(2, 3, TimeUnit.SECONDS))
                Run(responses, probe.requests.toList(), app.environment.getProperty("spring.main.keep-alive"))
            }
        assertFalse(app.isActive)
        probe.ticks.drainPermits()
        assertFalse(probe.ticks.tryAcquire(250, TimeUnit.MILLISECONDS))
        return results
    }

    @Test
    fun mvcThreadModeAndLifecycle() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val platform = runServer(mysql, true)
            val default = runServer(mysql, false)
            assertEquals(platform.results, default.results)
            assertEquals(listOf(false, false), platform.threads)
            assertEquals(listOf(true, true), default.threads)
            assertEquals("true", default.keepAlive)
        }
    }
}
