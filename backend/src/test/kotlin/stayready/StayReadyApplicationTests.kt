package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StayReadyApplicationTests {
    @Test
    fun controlDisabledByDefault(
        @LocalServerPort port: Int,
    ) {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:$port/__control"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding())
        assertEquals(404, response.statusCode())
    }

    @Test
    fun healthReportsUp(
        @LocalServerPort port: Int,
    ) {
        val uri = URI.create("http://127.0.0.1:$port/actuator/health")
        val request = HttpRequest.newBuilder(uri).GET().build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertEquals("UP", JsonMapper().readTree(response.body())["status"].asString())
    }
}
