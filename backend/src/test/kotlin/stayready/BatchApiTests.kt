package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import stayready.shared.clock.application.VirtualClock
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import kotlin.test.assertEquals

class BatchApiTests {
    @Test
    fun b01C01ToC04BatchReplayAtMidnight() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    """--E2E_TOKENS={"operator":"a","worker":"d"}""",
                    "--E2E_CLOCK=2026-12-16T14:59:59Z",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    HttpClient.newHttpClient().use {
                        exercise(app.getBean(VirtualClock::class.java), jdbc, it, "http://127.0.0.1:$port/api/v1/properties")
                    }
                }
        }
    }

    private fun exercise(
        clock: VirtualClock,
        jdbc: JdbcTemplate,
        client: HttpClient,
        base: String,
    ) {
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10) PRIMARY KEY,time_zone VARCHAR(40))")
        jdbc.execute(
            "CREATE TABLE scheduled_property_check(property_id VARCHAR(10),check_id VARCHAR(128),local_date DATE,status VARCHAR(20)," +
                "updated_at DATETIME(6),PRIMARY KEY(property_id,check_id))",
        )
        val mapper = JsonMapper()
        val today = """{"localDate":"2026-12-16"}"""
        val tomorrow = """{"localDate":"2026-12-17"}"""

        fun request(
            body: String? = null,
            id: String = "b1",
            token: String = "d",
        ): HttpRequest {
            val url = URI.create("$base/p1/readiness-checks/$id")
            val builder = HttpRequest.newBuilder(url).header("Authorization", "Bearer $token").header("Content-Type", "application/json")
            if (body != null) builder.PUT(HttpRequest.BodyPublishers.ofString(body))
            return builder.build()
        }

        fun send(
            request: HttpRequest,
            status: Int,
        ): HttpResponse<String> {
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            assertEquals(status, response.statusCode(), response.body())
            return response
        }
        send(request(today), 404)
        jdbc.update("INSERT INTO property VALUES ('p1','Asia/Seoul')")
        send(request(), 404)
        send(request(today, token = "a"), 403)
        send(request(token = "a"), 403)
        for (body in listOf("{}", """{"localDate":"2026-02-29"}""", tomorrow)) send(request(body), 400)
        val calls = List(8) { client.sendAsync(request(today), HttpResponse.BodyHandlers.ofString()) }
        val responses = calls.map { it.join() }
        assertEquals(List(7) { 200 } + 201, responses.map { it.statusCode() }.sorted())
        val pending = send(request(), 200).body()
        assertEquals("pending", mapper.readTree(pending)["status"].asString())
        for (response in responses) {
            assertEquals("/api/v1/properties/p1/readiness-checks/b1", response.headers().firstValue("Location").orElseThrow())
            assertEquals(pending, response.body())
        }
        clock.set(Instant.parse("2026-12-16T15:00:00Z"))
        assertEquals("idempotency-conflict", mapper.readTree(send(request(tomorrow), 409).body())["code"].asString())
        send(request(today, "b2"), 400)
        send(request(tomorrow, "b2"), 201)
        for ((id, status, body) in listOf(Triple("b1", "succeeded", today), Triple("b2", "failed", tomorrow))) {
            jdbc.update("UPDATE scheduled_property_check SET status=?,updated_at='2026-12-16 15:00:00.123456' WHERE check_id=?", status, id)
            val before = jdbc.queryForList("SELECT * FROM scheduled_property_check ORDER BY check_id")
            assertEquals(2, before.size)
            val result = send(request(id = id), 200).body()
            assertEquals(id, mapper.readTree(result)["id"].asString())
            assertEquals(status, mapper.readTree(result)["status"].asString())
            assertEquals("2026-12-16T15:00:00.123456Z", mapper.readTree(result)["updatedAt"].asString())
            assertEquals(result, send(request(body, id), 200).body())
            assertEquals(before, jdbc.queryForList("SELECT * FROM scheduled_property_check ORDER BY check_id"))
        }
    }
}
