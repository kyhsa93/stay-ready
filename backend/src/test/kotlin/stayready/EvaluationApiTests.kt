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

class EvaluationApiTests {
    @Test
    fun u11AllSitesRequiredAndRatiosPerComparison() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .run(
                    "--server.port=0",
                    """--E2E_TOKENS={"operator":"a","limited-evaluator":"l","evaluator":"e"}""",
                    "--MYSQL_HOST=" + mysql.host,
                    "--MYSQL_PORT=" + mysql.firstMappedPort,
                    "--MYSQL_DATABASE=" + mysql.databaseName,
                    "--MYSQL_USER=" + mysql.username,
                    "--MYSQL_PWD=" + mysql.password,
                ).use { app ->
                    val jdbc = app.getBean(JdbcTemplate::class.java)
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    HttpClient.newHttpClient().use { exercise(jdbc, it, "http://127.0.0.1:$port/api/v1/evaluation-runs") }
                }
        }
    }

    private fun exercise(
        jdbc: JdbcTemplate,
        client: HttpClient,
        base: String,
    ) {
        val mapper = JsonMapper()

        fun report(
            run: String = "r",
            token: String = "e",
            status: Int = 200,
        ): JsonNode {
            val request = HttpRequest.newBuilder(URI.create("$base/$run")).header("Authorization", "Bearer $token").build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            assertEquals(status, response.statusCode(), response.body())
            return mapper.readTree(response.body())
        }
        jdbc.execute("CREATE TABLE evaluation_run(run_id VARCHAR(8),sample_size BIGINT)")
        jdbc.execute("CREATE TABLE evaluation_property(run_id VARCHAR(8),property_id VARCHAR(8))")
        jdbc.execute(
            "CREATE TABLE evaluation_comparison(run_id VARCHAR(8),comparison_id VARCHAR(8),exception_fraction DOUBLE," +
                "review_seconds BIGINT,method VARCHAR(32))",
        )
        jdbc.execute(
            "CREATE TABLE evaluation_metric(run_id VARCHAR(8),comparison_id VARCHAR(8),metric VARCHAR(32),numerator DOUBLE," +
                "denominator DOUBLE,value DOUBLE GENERATED ALWAYS AS (numerator/NULLIF(denominator,0)) VIRTUAL)",
        )
        jdbc.execute(
            "CREATE TABLE evaluation_case(run_id VARCHAR(8),comparison_id VARCHAR(8),case_id VARCHAR(8),kind VARCHAR(32)," +
                "reservation_id VARCHAR(8),problem_id VARCHAR(8),notice_id VARCHAR(8),occurred_at DATETIME(6)," +
                "expected_result TEXT,observed_result TEXT)",
        )
        jdbc.update("INSERT INTO evaluation_run VALUES ('r',3),('one',0),('orphan',0)")
        jdbc.update("INSERT INTO evaluation_property VALUES ('r','p1'),('r','p2'),('one','p1')")
        jdbc.update("INSERT INTO evaluation_comparison VALUES ('r','b',0.2,60,'exception-review'),('r','a',0,100,'full-review')")
        jdbc.update(
            "INSERT INTO evaluation_metric(run_id,comparison_id,metric,numerator,denominator) VALUES " +
                "('r','a','miss-rate',0,0),('r','b','miss-rate',1,2),('one','b','miss-rate',1,1)",
        )
        jdbc.update(
            "INSERT INTO evaluation_case VALUES " +
                "('r','b','1','wrong-room-notice','A',NULL,'n1','2026-12-16 06:00:00.123456','1205','1203')",
        )
        report(token = "a", status = 403)
        report(token = "bad", status = 401)
        report(token = "l", status = 404)
        report("missing", status = 404)
        report("orphan", status = 404)
        assertEquals(0, report("one", "l")["sampleSize"].asInt())
        val result = report()
        assertEquals(3, result["sampleSize"].asInt())
        val comparisons = result["comparisons"]
        assertEquals(2, comparisons.size())
        assertEquals("full-review", comparisons[0]["method"].asString())
        assertEquals(5, comparisons[0]["metrics"].size())
        assertTrue(comparisons[0]["metrics"]["miss-rate"]["value"].isNull)
        assertEquals(0.5, comparisons[1]["metrics"]["miss-rate"]["value"].asDouble())
        val wrong = result["cases"].single()
        assertEquals("n1", wrong["noticeId"].asString())
        assertTrue(wrong["problemId"].isNull)
        assertEquals("2026-12-16T06:00:00.123456Z", wrong["occurredAt"].asString())
        assertEquals("1205", wrong["expected"].asString())
        assertEquals("1203", wrong["observed"].asString())
    }
}
