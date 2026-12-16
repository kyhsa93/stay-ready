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

class PropertyApiTests {
    @Test
    fun allowedSitesAreReadOnlyAndPaginated() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val tokens = """{"operator":"a","both":"b","empty":"c","worker":"d"}"""
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    "--E2E_TOKENS=$tokens",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    jdbc.execute("CREATE TABLE property(property_id VARCHAR(128) PRIMARY KEY,name VARCHAR(128),time_zone VARCHAR(128))")
                    jdbc.update("INSERT INTO property VALUES ('p2','나','America/New_York'),('p1','가','Asia/Seoul'),('p3','다','UTC')")

                    fun snapshot() = jdbc.queryForList("SELECT * FROM property ORDER BY property_id")
                    val before = snapshot()
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    val client = HttpClient.newHttpClient()
                    val mapper = JsonMapper()

                    fun get(
                        token: String?,
                        status: Int = 200,
                        query: String = "",
                    ): JsonNode {
                        val url = URI.create("http://127.0.0.1:$port/api/v1/properties$query")
                        val builder = HttpRequest.newBuilder(url)
                        if (token != null) builder.header("Authorization", "Bearer $token")
                        val response = client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString())
                        assertEquals(status, response.statusCode(), response.body())
                        assertEquals(before, snapshot())
                        return mapper.readTree(response.body())
                    }
                    assertEquals("authentication-required", get(null, 401)["code"].asString())
                    assertEquals("authentication-required", get("invalid", 401)["code"].asString())
                    assertEquals("access-denied", get("d", 403)["code"].asString())
                    for (bad in listOf("?limit=0", "?limit=101", "?limit=", "?cursor=broken")) {
                        assertEquals("invalid-parameter", get("a", 400, bad)["code"].asString())
                    }
                    val p1 = """{"id":"p1","name":"가","timeZone":"Asia/Seoul"}"""
                    val p2 = """{"id":"p2","name":"나","timeZone":"America/New_York"}"""
                    for ((token, items) in mapOf("a" to p1, "b" to "$p1,$p2", "c" to "")) {
                        assertEquals(mapper.readTree("""{"items":[$items],"nextCursor":null}"""), get(token))
                    }
                    val page = get("b", query = "?limit=1")
                    assertEquals(mapper.readTree("[$p1]"), page["items"])
                    val last = get("b", query = "?cursor=" + page["nextCursor"].asString())
                    assertEquals(mapper.readTree("[$p2]"), last["items"])
                    assertTrue(last["nextCursor"].isNull)
                }
        }
    }
}
