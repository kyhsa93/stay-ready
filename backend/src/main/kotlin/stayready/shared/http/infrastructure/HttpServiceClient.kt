package stayready.shared.http.infrastructure

import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import stayready.shared.http.application.CallDeadline
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.ServiceResponse
import stayready.shared.http.application.fieldText
import stayready.shared.security.application.RuntimeSettings
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Component
class HttpServiceClient(
    env: Environment,
    mapper: JsonMapper,
) : ServiceClient,
    AutoCloseable {
    private val settings = RuntimeSettings.from(env)
    private val worker = mapper.readTree(env.getProperty("E2E_TOKENS", "{}")).takeIf { it.has("worker") }?.fieldText("worker")

    private class Limit(
        limit: RuntimeSettings.Limit,
    ) {
        val permits = Semaphore(limit.concurrent, true)
        val waitMillis = limit.timeout.toLong()
    }

    private val limits = settings.limits.mapValues { Limit(it.value) }
    private val timeout = Duration.ofSeconds(5)
    private val http =
        HttpClient
            .newBuilder()
            .connectTimeout(timeout)
            .version(HttpClient.Version.HTTP_1_1)
            .build()

    override fun exchange(
        service: String,
        propertyId: String,
        path: List<String>,
        query: Map<String, String>,
        method: String,
        body: String?,
    ): ServiceResponse? {
        val token = worker ?: return null
        return try {
            val base = settings.urls[service] ?: return null
            require(settings.simulation || base.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+")))
            val route =
                (listOf(propertyId) + path).joinToString("/") {
                    require(it.isNotBlank() && it != "." && it != "..")
                    encode(it)
                }
            val params = query.entries.joinToString("&") { (key, value) -> encode(key) + "=" + encode(value) }
            val uri = URI.create("$base/api/v1/properties/$route" + if (params.isEmpty()) "" else "?$params")
            val request = HttpRequest.newBuilder(uri).header("Authorization", "Bearer $token")
            if (body != null) request.header("Content-Type", "application/json")
            request.method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            send(limits[service] ?: return null, request)
        } catch (_: ExecutionException) {
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun send(
        limit: Limit,
        request: HttpRequest.Builder,
    ): ServiceResponse? {
        try {
            if (!limit.permits.tryAcquire(CallDeadline.limit(TimeUnit.MILLISECONDS.toNanos(limit.waitMillis)), TimeUnit.NANOSECONDS)) {
                return ServiceResponse(0, "", "permit-timeout")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return ServiceResponse(0, "", "permit-interrupted")
        }
        try {
            val nanos = CallDeadline.limit(timeout.toNanos())
            if (nanos == 0L) return null
            val deadline = System.nanoTime() + nanos
            val pending = http.sendAsync(request.timeout(Duration.ofNanos(nanos)).build(), HttpResponse.BodyHandlers.ofString())
            val response =
                try {
                    pending.get((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
                } catch (_: TimeoutException) {
                    return null
                } finally {
                    if (!pending.isDone) pending.cancel(true)
                }
            return ServiceResponse(response.statusCode(), response.body())
        } finally {
            limit.permits.release()
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    override fun close() = http.close()
}
