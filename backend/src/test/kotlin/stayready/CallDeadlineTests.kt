package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.shared.http.application.CallDeadline
import stayready.shared.http.infrastructure.HttpServiceClient
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CallDeadlineTests {
    @Test
    fun slowPmsReturnsPermitAndRestoresCallerBudget() = verifyTimeout(false)

    @Test
    fun stalledBodyReturnsPermit() = verifyTimeout(true)

    private fun verifyTimeout(partial: Boolean) {
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            server.executor = pool
            server.createContext("/") { exchange ->
                exchange.use {
                    if (it.requestURI.path.endsWith("/hold")) {
                        if (partial) {
                            it.sendResponseHeaders(200, 10)
                            it.responseBody.write(65)
                            it.responseBody.flush()
                        }
                        entered.countDown()
                        release.await(4, TimeUnit.SECONDS)
                    } else {
                        it.sendResponseHeaders(200, -1)
                    }
                }
            }
            server.start()
            try {
                val env =
                    MockEnvironment()
                        .withProperty("E2E_TOKENS", """{"worker":"test"}""")
                        .withProperty("E2E_URLS", """{"pms":"http://127.0.0.1:${server.address.port}"}""")
                        .withProperty("HTTP_PMS_MAX_CONCURRENT", "1")
                        .withProperty("HTTP_PMS_PERMIT_TIMEOUT_MS", "0")
                HttpServiceClient(env, JsonMapper()).use { client ->
                    fun read(path: String) = client.exchange("pms", "p", listOf(path))
                    assertEquals(200, read("warmup")?.status)
                    val start = System.nanoTime()
                    assertNull(CallDeadline(Duration.ofMillis(500)).within { read("hold") })
                    assertEquals(0L, entered.count)
                    assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2))
                    assertEquals(200, read("again")?.status)
                }
            } finally {
                release.countDown()
                server.stop(0)
            }
        }
    }
}
