package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import stayready.shared.clock.application.VirtualClock
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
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
                    "--E2E_CLOCK=2026-12-16T06:30:00Z",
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
                    assertEquals("access-denied", get("a", 403, "/p2/readiness-summary")["code"].asString())
                    assertEquals("access-denied", get("a", 403, "/p2/arrivals")["code"].asString())
                    u02X04(jdbc, app.getBean(VirtualClock::class.java)) { path, status -> get("a", status, "/p1/$path") }
                    client.close()
                }
        }
    }

    private fun u02X04(
        jdbc: JdbcTemplate,
        clock: VirtualClock,
        get: (String, Int) -> JsonNode,
    ) {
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

        fun assertSummary(
            date: String,
            ready: Int,
            notReady: Int,
            urgent: Int,
        ) {
            val result = get("readiness-summary", 200)
            val rows = get("arrivals", 200)["items"]
            assertEquals(ready + notReady, rows.size())
            assertEquals(ready, rows.count { it["readiness"].asString() == "ready" })
            assertEquals(urgent, rows.count { it["priority"].asString() == "urgent" })
            if (date == "2026-12-17") assertEquals("F", rows[0]["reservationId"].asString())
            assertEquals(date, result["localDate"].asString())
            assertEquals(clock.instant(), Instant.parse(result["asOf"].asString()))
            assertEquals(ready + notReady, result["total"].asInt())
            assertEquals(ready, result["ready"].asInt())
            assertEquals(notReady, result["notReady"].asInt())
            assertEquals(urgent, result["urgent"].asInt())
        }
        val today = "2026-12-16"
        assertSummary(today, 0, 0, 0)
        val insert = "INSERT INTO arrival VALUES(?,?,?,?,'1205',?,?,?,NULL)"
        for (id in listOf("A", "B", "C", "D", "E", "F", "G")) {
            val date = if (id == "F") "2026-12-17" else today
            jdbc.update(
                insert,
                if (id == "G") "p2" else "p1",
                id,
                date,
                "$date 07:00:00",
                if (id == "E") "cancelled" else "confirmed",
                when (id) {
                    "B", "D" -> "not-ready"
                    "E" -> "excluded"
                    else -> "ready"
                },
                if (id in listOf("B", "C")) "urgent" else "normal",
            )
        }
        val original = jdbc.queryForList("SELECT * FROM arrival ORDER BY reservation_id")
        val first = get("arrivals?limit=1&priority=urgent", 200)
        val cursor = first["nextCursor"].asString()
        assertEquals("B", first["items"][0]["reservationId"].asString())
        val last = get("arrivals?limit=1&priority=urgent&cursor=$cursor", 200)
        assertEquals("C", last["items"][0]["reservationId"].asString())
        assertEquals(true, last["nextCursor"].isNull)
        for (bad in listOf("limit=0", "limit=101", "limit=1.2", "limit=", "priority=", "readiness=excluded", "cursor=$cursor")) {
            assertEquals("invalid-parameter", get("arrivals?$bad", 400)["code"].asString())
        }
        assertSummary(today, 2, 2, 2)
        jdbc.update(
            "INSERT INTO readiness_check VALUES " +
                "('p1','A','old',1,'completed'),('p1','A','fresh',2,'completed'),('p1','A','x',3,'failed')",
        )
        val start = clock.instant()
        for (kind in listOf("reservation", "assignment", "housekeeping", "access", "notice")) {
            jdbc.update("INSERT INTO condition_observation VALUES ('fresh',?,'met',NULL,?,?,NULL)", kind, start, start)
        }
        clock.set(start.plusSeconds(119))
        assertSummary(today, 2, 2, 2)
        clock.set(start.plusSeconds(120))
        assertSummary(today, 1, 3, 3)
        val expired = get("arrivals?priority=urgent&readiness=not-ready", 200)["items"]
        assertEquals(listOf("A", "B"), expired.toList().map { it["reservationId"].asString() })
        assertEquals("expired", expired[0]["reasonCodes"][0].asString())
        assertEquals("1205", expired[0]["roomId"].asString())
        assertEquals("2026-12-16T07:00:00Z", expired[0]["checkInAt"].asString())
        clock.set(Instant.parse("2026-12-16T14:59:59Z"))
        assertSummary(today, 1, 3, 3)
        clock.set(Instant.parse("2026-12-16T15:00:00Z"))
        assertSummary("2026-12-17", 1, 0, 0)
        assertEquals(original, jdbc.queryForList("SELECT * FROM arrival ORDER BY reservation_id"))
    }
}
