package stayready

import com.zaxxer.hikari.HikariDataSource
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.event.ContextClosedEvent
import org.testcontainers.mysql.MySQLContainer
import stayready.reporting.application.WorkflowTasks
import stayready.shared.http.infrastructure.HttpServiceClient
import java.net.http.HttpClient
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ShutdownTests {
    @Test
    fun stopIntakeBeforeClosingResources() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val closing = CountDownLatch(1)
            val entered = CountDownLatch(2)
            val elapsed = CompletableFuture<Long>()
            val finished = CompletableFuture<Boolean>()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    "--WORKFLOW_SHUTDOWN_GRACE_MS=750",
                    "--E2E_CLOCK=2026-12-16T06:30:00Z",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    app.addApplicationListener { if (it is ContextClosedEvent) closing.countDown() }
                    val pool = app.getBean(HikariDataSource::class.java)
                    val service = app.getBean(HttpServiceClient::class.java)
                    val http =
                        HttpServiceClient::class.java.getDeclaredField("http").let {
                            it.isAccessible = true
                            it.get(service) as HttpClient
                        }
                    val tasks = app.getBean(WorkflowTasks::class.java)
                    tasks.execute {
                        entered.countDown()
                        val start = System.nanoTime()
                        try {
                            Thread.sleep(5000)
                        } catch (_: InterruptedException) {
                            elapsed.complete(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
                        }
                    }
                    tasks.execute {
                        entered.countDown()
                        try {
                            closing.await(3, TimeUnit.SECONDS)
                            Thread.sleep(250)
                            assertFailsWith<RejectedExecutionException> { tasks.execute {} }
                            finished.complete(!pool.isClosed && !http.isTerminated)
                        } catch (failure: Throwable) {
                            finished.completeExceptionally(failure)
                        }
                    }
                    assertTrue(entered.await(3, TimeUnit.SECONDS))
                }
            val millis = elapsed.get(1, TimeUnit.SECONDS)
            println("shutdown interrupt ms=$millis")
            assertTrue(millis in 700..3500, "interrupt ms=$millis")
            assertEquals(true, finished.get(1, TimeUnit.SECONDS))
        }
    }
}
