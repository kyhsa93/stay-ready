package stayready

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.CommandReply
import stayready.dispatch.application.CommandResult
import stayready.dispatch.infrastructure.HttpCommandGateway
import stayready.shared.http.application.ServiceResponse
import stayready.shared.http.infrastructure.HttpServiceClient
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServiceLimitTests {
    private val services = listOf("pms", "housekeeping", "access", "messaging")
    private val calls = ConcurrentLinkedQueue<String>()
    private val entered = Semaphore(0)
    private val release = Semaphore(0)
    private val released = Semaphore(0)
    private val pool = Executors.newVirtualThreadPerTaskExecutor()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = pool
            createContext("/") { exchange ->
                exchange.use {
                    val path = it.requestURI.path.substringAfterLast('/')
                    it.requestBody.readAllBytes()
                    calls.add("${it.requestMethod} $path")
                    if (path == "hold") {
                        entered.release()
                        release.tryAcquire(4, TimeUnit.SECONDS)
                        released.release()
                    }
                    if (path == "notice" && it.requestMethod == "PUT") return@use
                    val body =
                        """{"id":"notice","lastAttemptNo":0,"updatedAt":"2026-12-16T06:00:00Z","status":"succeeded","noticeId":"N"}"""
                    it.sendResponseHeaders(200, body.length.toLong())
                    it.responseBody.write(body.toByteArray())
                }
            }
            start()
        }
    private val mapper = JsonMapper()
    private val env =
        MockEnvironment()
            .withProperty("E2E_TOKENS", """{"worker":"test"}""")
            .withProperty("E2E_URLS", mapper.writeValueAsString(services.associateWith { "http://127.0.0.1:${server.address.port}" }))
            .apply {
                services.forEachIndexed { i, service ->
                    setProperty("HTTP_${service.uppercase()}_MAX_CONCURRENT", (i + 1).toString())
                    setProperty("HTTP_${service.uppercase()}_PERMIT_TIMEOUT_MS", (i * 100).toString())
                }
            }
    private val notice = Attempt("notice", 0, Command("other", "A", "guest-notice", 12, "1205", "{}"))

    @AfterEach
    fun stop() {
        release.release(100)
        server.stop(0)
        pool.close()
    }

    private fun reason(response: ServiceResponse?): String {
        val value = requireNotNull(response)
        assertEquals(0, value.status)
        assertEquals("", value.body)
        return requireNotNull(value.notSentReason)
    }

    private fun saturated(
        client: HttpServiceClient,
        service: String,
        action: () -> Unit,
    ) {
        val limit = services.indexOf(service) + 1
        val active = List(limit) { CompletableFuture.supplyAsync({ client.exchange(service, "p", listOf("hold")) }, pool) }
        try {
            assertTrue(entered.tryAcquire(limit, 2, TimeUnit.SECONDS))
            action()
            assertTrue(active.none { it.isDone })
        } finally {
            release.release(limit)
            active.forEach { assertEquals(200, it.get(3, TimeUnit.SECONDS)?.status) }
        }
    }

    @Test
    fun independentLimitsAndTimeout() {
        HttpServiceClient(env, mapper).use { client ->
            for (service in services) {
                saturated(client, service) {
                    for (other in services - service) {
                        assertEquals(200, client.exchange(other, "p", listOf("ok"))?.status)
                    }
                    val start = System.nanoTime()
                    val result = client.exchange(service, "other", listOf("blocked"), method = "PUT", body = "{}")
                    val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                    assertEquals("permit-timeout", reason(result))
                    val expected = services.indexOf(service) * 100L
                    assertTrue(elapsed in expected..expected + 90, "$service $elapsed")
                    assertEquals(0, calls.count { it == "PUT blocked" })
                }
                saturated(client, service) {}
            }
        }
    }

    @Test
    fun cancellationRestoresPermits() {
        env.setProperty("HTTP_PMS_PERMIT_TIMEOUT_MS", "1500")
        HttpServiceClient(env, mapper).use { client ->
            fun interrupt(path: String): ServiceResponse? {
                val done = CompletableFuture<Pair<ServiceResponse?, Boolean>>()
                val worker =
                    Thread.startVirtualThread {
                        val result = client.exchange("pms", "p", listOf(path))
                        done.complete(result to Thread.currentThread().isInterrupted)
                    }
                if (path == "hold") {
                    assertTrue(entered.tryAcquire(2, TimeUnit.SECONDS))
                } else {
                    val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
                    while (worker.state != Thread.State.TIMED_WAITING && !done.isDone && System.nanoTime() < until) Thread.sleep(1)
                }
                worker.interrupt()
                val (response, flag) = done.get(2, TimeUnit.SECONDS)
                assertTrue(flag)
                return response
            }
            saturated(client, "pms") {
                assertEquals("permit-interrupted", reason(interrupt("waiting")))
                assertEquals(0, calls.count { it == "GET waiting" })
            }
            released.drainPermits()
            assertNull(interrupt("hold"))
            release.release()
            assertTrue(released.tryAcquire(1, TimeUnit.SECONDS))
            saturated(client, "pms") {}
        }
    }

    @Test
    fun commandTimeoutAndLostReply() {
        HttpServiceClient(env, mapper).use { client ->
            val gateway = HttpCommandGateway(client, mapper)
            saturated(client, "messaging") {
                val result = gateway.submit(notice)
                assertIs<CommandReply.NotSent>(result)
                assertEquals("permit-timeout", result.reason)
                assertEquals(CommandReply.Unknown, gateway.lookup(notice))
                assertTrue(calls.none { it.endsWith(" notice") })
            }
            assertEquals(CommandReply.Unknown, gateway.submit(notice))
            val recovered = assertIs<CommandReply.Confirmed>(gateway.lookup(notice))
            assertIs<CommandResult.Succeeded>(recovered.result)
            assertEquals(listOf("PUT notice", "GET notice"), calls.filter { it.endsWith(" notice") })
            saturated(client, "messaging") {}
        }
    }

    @Test
    fun invalidSettingsRejected() {
        for ((field, value) in listOf("MAX_CONCURRENT" to "0", "PERMIT_TIMEOUT_MS" to "-1", "MAX_CONCURRENT" to "x")) {
            val configuration = MockEnvironment().withProperty("HTTP_PMS_$field", value)
            assertFailsWith<IllegalArgumentException> { HttpServiceClient(configuration, mapper).close() }
        }
    }
}
