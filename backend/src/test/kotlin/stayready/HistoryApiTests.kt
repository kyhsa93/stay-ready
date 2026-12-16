package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryApiTests {
    @Test
    fun u05StablePagesAcrossCancellationAndLaterEntries() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    """--E2E_TOKENS={"both":"b","worker":"d"}""",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    HttpClient.newHttpClient().use { exercise(jdbc, it, "http://127.0.0.1:$port/api/v1/properties") }
                }
        }
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        client: HttpClient,
        base: String,
    ) {
        historyTable(jdbc)
        jdbc.execute("CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),reservation_status VARCHAR(16))")
        jdbc.update("INSERT INTO arrival VALUES ('p1','A','cancelled'),('p1','B','confirmed'),('p2','A','confirmed')")
        val mapper = JsonMapper()

        fun get(
            query: String = "",
            status: Int = 200,
            property: String = "p1",
            id: String = "A",
        ): JsonNode {
            val url = URI.create("$base/$property/reservations/$id/history$query")
            val request =
                HttpRequest
                    .newBuilder(url)
                    .header("Authorization", "Bearer b")
                    .GET()
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            assertEquals(status, response.statusCode(), response.body())
            return mapper.readTree(response.body())
        }

        assertEquals(mapper.readTree("""{"items":[],"nextCursor":null}"""), get())
        val insert =
            "INSERT INTO reservation_history(property_id,reservation_id,occurred_at,kind,result,operation_key,change_id) " +
                "VALUES('p1','A','2026-12-16 06:30:00.123456','assignment-change',?,?,'c1')"
        jdbc.update(insert, "scheduled", "key")
        jdbc.update(insert, "in-flight", "key")
        val page = get("?limit=1")
        val first = page["items"].single()
        assertEquals("in-flight", first["result"].asString())
        assertEquals("key", first["operationKey"].asString())
        assertEquals("c1", first["roomChangeId"].asString())
        assertEquals("2026-12-16T06:30:00.123456Z", first["occurredAt"].asString())
        val next = "?cursor=" + page["nextCursor"].asString()
        jdbc.update(insert, "succeeded", "key")
        val snapshot = jdbc.queryForList("SELECT * FROM reservation_history ORDER BY history_id")
        val last = get(next)
        assertEquals("scheduled", last["items"].single()["result"].asString())
        assertTrue(last["nextCursor"].isNull)
        assertEquals(last, get(next))
        get(next, 400, property = "p2")
        get(next, 400, id = "B")
        get(status = 404, property = "p2", id = "B")
        for (invalid in listOf("limit=0", "limit=101", "limit=", "cursor=", "cursor=broken")) {
            assertEquals("invalid-parameter", get("?$invalid", 400)["code"].asString())
        }
        assertEquals(snapshot, jdbc.queryForList("SELECT * FROM reservation_history ORDER BY history_id"))
    }
}
