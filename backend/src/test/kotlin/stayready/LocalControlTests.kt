package stayready

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Instant
import kotlin.test.assertEquals

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "E2E_CONTROL_ENABLED=1",
        "E2E_CLOCK=2026-12-16T06:30:00Z",
        """E2E_TOKENS={"worker":"worker-token","operator":"operator-token"}""",
    ],
)
class LocalControlTests {
    @Test
    fun onlyWorkerCanMoveClock(
        @LocalServerPort port: Int,
        @Autowired clock: Clock,
    ) {
        val client = HttpClient.newHttpClient()

        fun post(
            token: String?,
            service: String = "app",
            at: String = "2026-12-17T00:00:00+09:00",
        ): Int {
            val request =
                HttpRequest
                    .newBuilder(URI.create("http://127.0.0.1:$port/__control"))
                    .header("Content-Type", "application/json")
                    .POST(
                        HttpRequest.BodyPublishers
                            .ofString("""{"service":"$service","action":"set-clock","details":{"at":"$at"}}"""),
                    )
            if (token != null) request.header("Authorization", "Bearer $token")
            return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
        }
        assertEquals(401, post(null))
        assertEquals(403, post("operator-token"))
        assertEquals(400, post("worker-token", "pms"))
        assertEquals(400, post("worker-token", at = "invalid"))
        assertEquals(Instant.parse("2026-12-16T06:30:00Z"), clock.instant())
        assertEquals(200, post("worker-token"))
        assertEquals(Instant.parse("2026-12-16T15:00:00Z"), clock.instant())
    }
}
