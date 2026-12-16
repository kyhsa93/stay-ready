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
import java.util.concurrent.CompletableFuture
import kotlin.test.assertEquals

class ManualCheckApiTests {
    @Test
    fun u07X03Tc44ReplaySurvivesCancellationAndConcurrentRequests() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    """--E2E_TOKENS={"operator":"a","both":"b","worker":"d"}""",
                    "--E2E_CLOCK=2026-12-16T06:30:00Z",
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
        jdbc.execute("CREATE TABLE property(property_id VARCHAR(10) PRIMARY KEY,time_zone VARCHAR(40))")
        jdbc.update("INSERT INTO property VALUES ('p1','Asia/Seoul'),('p2','Asia/Seoul')")
        jdbc.execute(
            "CREATE TABLE arrival(property_id VARCHAR(10),reservation_id VARCHAR(10),check_generation BIGINT," +
                "reservation_version BIGINT,assignment_version BIGINT,reservation_status VARCHAR(20)," +
                "readiness VARCHAR(20),check_in_date DATE,row_version BIGINT,PRIMARY KEY(property_id,reservation_id))",
        )
        jdbc.execute(
            "CREATE TABLE readiness_check(check_id VARCHAR(128) PRIMARY KEY,property_id VARCHAR(10),reservation_id VARCHAR(10)," +
                "generation BIGINT,trigger_kind VARCHAR(20),request_key VARCHAR(128),assignment_version BIGINT," +
                "notice_id VARCHAR(128),requested_at DATETIME(6),finished_at DATETIME(6),status VARCHAR(20),verdict VARCHAR(20)," +
                "error_code VARCHAR(128),superseded_by VARCHAR(128),UNIQUE(property_id,reservation_id,generation)," +
                "UNIQUE(property_id,reservation_id,request_key))",
        )
        for ((site, id) in listOf("p1" to "A", "p1" to "B", "p2" to "A")) {
            jdbc.update("INSERT INTO arrival VALUES(?,?,3,1,2,'confirmed','ready','2026-12-16',0)", site, id)
        }

        fun post(
            key: String? = "k1",
            site: String = "p1",
            id: String = "A",
            token: String = "b",
            body: String = "",
        ): CompletableFuture<HttpResponse<String>> {
            val request =
                HttpRequest
                    .newBuilder(URI.create("$base/$site/arrivals/$id/readiness-checks"))
                    .header("Authorization", "Bearer $token")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
            if (key != null) request.header("Idempotency-Key", key)
            return client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString())
        }

        fun location(response: HttpResponse<String>) = response.headers().firstValue("Location").orElseThrow()
        val mapper = JsonMapper()
        val batch = List(8) { post() }.map { it.join() }
        assertEquals(List(7) { 200 } + 201, batch.map { it.statusCode() }.sorted())
        val original = batch.first()
        val check = mapper.readTree(original.body())
        val checkId = check["id"].asString()
        assertEquals("pending", check["status"].asString())
        assertEquals("2026-12-16T06:30:00Z", check["requestedAt"].asString())
        assertEquals("/api/v1/properties/p1/reservations/A/readiness-checks/$checkId", location(original))
        assertEquals(1, batch.map(::location).distinct().size)
        val others = listOf(post(site = "p2").join(), post(id = "B").join(), post("k2").join())
        assertEquals(listOf(201, 201, 201), others.map { it.statusCode() })
        assertEquals(4, (others + original).map(::location).distinct().size)
        verifyCheckResults(jdbc, client, base, location(original), others.map(::location))
        assertEquals(403, post(site = "p2", token = "a").join().statusCode())
        assertEquals(404, post(id = "C").join().statusCode())
        assertEquals(400, post(null).join().statusCode())
        assertEquals(400, post(body = "{}").join().statusCode())
        jdbc.update("UPDATE arrival SET check_in_date='2026-12-17' WHERE reservation_id='B'")
        assertEquals(404, post("new", id = "B").join().statusCode())
        assertEquals(200, post(id = "B").join().statusCode())
        jdbc.update("UPDATE arrival SET reservation_status='cancelled',readiness='excluded'")
        jdbc.update("UPDATE readiness_check SET status='completed',verdict='excluded',finished_at=requested_at WHERE check_id=?", checkId)
        val replay = post().join()
        assertEquals(200, replay.statusCode())
        assertEquals(location(original), location(replay))
        assertEquals("excluded", mapper.readTree(replay.body())["readiness"].asString())
        val excluded =
            client.send(
                HttpRequest.newBuilder(URI.create(base).resolve(location(replay))).header("Authorization", "Bearer b").build(),
                HttpResponse.BodyHandlers.ofString(),
            )
        assertEquals(200, excluded.statusCode())
        assertEquals(replay.body(), excluded.body())
        assertEquals(false, mapper.readTree(excluded.body()).has("conditions"))
        assertEquals(404, post("new").join().statusCode())
        assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM readiness_check", Int::class.java))
        assertEquals(
            listOf(5L, 4L, 4L),
            jdbc.queryForList("SELECT check_generation FROM arrival ORDER BY property_id,reservation_id", Long::class.java),
        )
    }

    private fun verifyCheckResults(
        jdbc: JdbcTemplate,
        client: HttpClient,
        base: String,
        original: String,
        others: List<String>,
    ) {
        val mapper = JsonMapper()

        fun get(
            path: String,
            expected: Int = 200,
            token: String = "b",
        ): JsonNode {
            val request = HttpRequest.newBuilder(URI.create(base).resolve(path)).header("Authorization", "Bearer $token").build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            assertEquals(expected, response.statusCode(), response.body())
            return mapper.readTree(response.body())
        }
        val (differentSite, differentReservation, newer) = others
        assertEquals("pending", get(original)["status"].asString())
        get(original.replace("/p1/", "/p2/"), 404)
        get(original.replace("/A/", "/B/"), 404)
        get(differentSite, 403, "a")
        val oldId = original.substringAfterLast('/')
        val newerId = newer.substringAfterLast('/')
        jdbc.execute(
            "CREATE TABLE condition_observation(check_id VARCHAR(128),condition_kind VARCHAR(30),status VARCHAR(16)," +
                "reason_code VARCHAR(64),last_confirmed_at DATETIME(6))",
        )
        jdbc.update(
            "UPDATE readiness_check SET status='failed',finished_at=requested_at,error_code='source-unavailable' WHERE check_id=?",
            differentReservation.substringAfterLast('/'),
        )
        jdbc.update("UPDATE readiness_check SET status='completed',finished_at=requested_at,verdict='not-ready' WHERE check_id=?", newerId)
        jdbc.update("INSERT INTO condition_observation VALUES (?,'assignment','unmet','unassigned','2026-12-16 06:29:30')", newerId)
        jdbc
            .update(
                "UPDATE readiness_check SET status='superseded',finished_at=requested_at,superseded_by=? WHERE check_id=?",
                newerId,
                oldId,
            )
        val before = jdbc.queryForList("SELECT * FROM readiness_check ORDER BY check_id")
        val failed = get(differentReservation)
        assertEquals("failed", failed["status"].asString())
        assertEquals("source-unavailable", failed["reasonCode"].asString())
        assertEquals(false, failed.has("checkedAt"))
        val old = get(original)
        assertEquals("superseded", old["status"].asString())
        assertEquals(false, old.has("readiness"))
        assertEquals(false, old.has("conditions"))
        assertEquals(newerId, old["supersededByCheckId"].asString())
        val result = get(original.substringBeforeLast('/') + "/" + old["supersededByCheckId"].asString())
        assertEquals("completed", result["status"].asString())
        assertEquals("not-ready", result["readiness"].asString())
        assertEquals("2026-12-16T06:30:00Z", result["checkedAt"].asString())
        val conditions = result["conditions"]
        assertEquals(5, conditions.size())
        assertEquals("unassigned", conditions["assignment"]["reasonCode"].asString())
        assertEquals("2026-12-16T06:29:30Z", conditions["assignment"]["lastConfirmedAt"].asString())
        assertEquals("unknown", conditions["access"]["status"].asString())
        assertEquals(before, jdbc.queryForList("SELECT * FROM readiness_check ORDER BY check_id"))
        jdbc.update("UPDATE readiness_check SET status='pending',finished_at=NULL,superseded_by=NULL WHERE check_id=?", oldId)
    }
}
