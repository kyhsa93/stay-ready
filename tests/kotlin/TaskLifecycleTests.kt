package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.InvocationTargetException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TaskLifecycleTests {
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

    private fun tasks(
        app: ApplicationContext,
        name: String,
    ): (Runnable) -> Unit {
        val type = assertNotNull(runCatching { Class.forName("stayready.$name") }.getOrNull(), name)
        val target = app.getBean(type)
        assertFalse(target is Executor)
        val method = type.getMethod("execute", Runnable::class.java)
        return { task ->
            try {
                method.invoke(target, task)
            } catch (failure: InvocationTargetException) {
                throw failure.targetException
            }
        }
    }

    @Test
    fun namedWorkersLeaveMvcAvailableAndStopWithContext() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val app =
                SpringApplicationBuilder(StayReadyApplication::class.java).run(
                    "--server.port=0",
                    "--E2E_CLOCK=$now",
                    """--E2E_TOKENS={"operator":"a"}""",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                )
            val running = AtomicInteger()
            val interrupted = AtomicInteger()
            val gate = CountDownLatch(1)
            val workers =
                app.use {
                    seed(app.getBean(JdbcTemplate::class.java))
                    val mvc = app.getBean("applicationTaskExecutor", Executor::class.java)
                    val contracts =
                        mapOf(
                            "workflow" to tasks(app, "reporting.application.WorkflowTasks"),
                            "check" to tasks(app, "readiness.application.CheckTasks"),
                        )
                    contracts.forEach { (source, execute) ->
                        val started = CompletableFuture<Thread>()
                        execute(
                            Runnable {
                                running.incrementAndGet()
                                started.complete(Thread.currentThread())
                                try {
                                    gate.await(15, TimeUnit.SECONDS)
                                } catch (_: InterruptedException) {
                                    interrupted.incrementAndGet()
                                    Thread.currentThread().interrupt()
                                } finally {
                                    running.decrementAndGet()
                                }
                            },
                        )
                        val thread = started.get(3, TimeUnit.SECONDS)
                        assertTrue(thread.isVirtual)
                        assertTrue(thread.name.matches(Regex("stayready-$source-[0-9]+")), thread.name)
                    }
                    val mvcName = CompletableFuture.supplyAsync({ Thread.currentThread().name }, mvc).get(3, TimeUnit.SECONDS)
                    assertFalse(mvcName.startsWith("stayready-workflow-") || mvcName.startsWith("stayready-check-"))
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    HttpClient.newHttpClient().use { client ->
                        val uri = URI.create("http://127.0.0.1:$port/api/v1/properties/p1/arrivals/A")
                        val request =
                            HttpRequest
                                .newBuilder(uri)
                                .header("Authorization", "Bearer a")
                                .GET()
                                .build()
                        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
                        assertEquals(200, response.statusCode())
                        assertEquals("ready", JsonMapper().readTree(response.body())["readiness"].asString())
                    }
                    assertEquals(2, running.get())
                    contracts.values
                }
            assertEquals(0, running.get())
            assertEquals(2, interrupted.get())
            val late = AtomicInteger()
            workers.forEach { execute ->
                assertFailsWith<RejectedExecutionException> { execute(Runnable { late.incrementAndGet() }) }
            }
            assertEquals(0, late.get())
        }
    }
}
