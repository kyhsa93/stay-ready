package stayready

import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import org.testcontainers.mysql.MySQLContainer
import stayready.shared.security.application.AccessScope
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.assertEquals

@Profile("access-probe")
@RestController
class AccessProbeController(
    private val jdbc: JdbcTemplate,
) {
    @GetMapping("/api/v1/properties/{property}/probe/{reservation}")
    fun probe(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable property: String,
        @PathVariable reservation: String,
    ): String {
        scope.requireResource(property == "p1" && reservation == "A")
        jdbc.update("INSERT INTO probe VALUES(1)")
        return scope.actor
    }

    @GetMapping("/api/v1/evaluation-runs/probe/mixed")
    fun mixed(
        @RequestAttribute("accessScope") scope: AccessScope,
    ) {
        scope.requireRun(listOf("p1", "p2"))
    }
}

class ApiAccessTests {
    @Test
    fun enforcesScopeBeforeMutation() {
        MySQLContainer("mysql:26.10.0.1").use { mysql ->
            mysql.start()
            val tokens = """{"operator":"a","both":"b","limited-evaluator":"c","evaluator":"d","pms":"e","worker":"f"}"""
            SpringApplicationBuilder(StayReadyApplication::class.java)
                .profiles("access-probe")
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
                    jdbc.execute("CREATE TABLE probe (id INT)")
                    val port = requireNotNull((app as ServletWebServerApplicationContext).webServer).port
                    val client = HttpClient.newHttpClient()

                    fun verify(
                        path: String,
                        token: String?,
                        status: Int,
                        code: String? = null,
                    ) {
                        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/" + path))
                        if (token != null) builder.header("Authorization", "Bearer $token")
                        val response = client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString())
                        assertEquals(status, response.statusCode(), path)
                        if (code != null) assertEquals(code, JsonMapper().readTree(response.body())["code"].asString())
                    }
                    val path = "properties/p1/probe/A"
                    verify(path, null, 401, "authentication-required")
                    verify(path, "invalid", 401, "authentication-required")
                    verify("properties/p2/probe/A", "a", 403, "access-denied")
                    verify("properties/p1/probe/B", "a", 404, "resource-not-found")
                    verify(path, "e", 403, "access-denied")
                    verify(path, "f", 403, "access-denied")
                    verify("evaluation-runs/probe/mixed", "a", 403, "access-denied")
                    verify("evaluation-runs/probe/mixed", "c", 404, "resource-not-found")
                    verify("evaluation-runs/probe/mixed", "d", 200)
                    assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM probe", Int::class.java))
                    verify(path, "a", 200)
                    assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM probe", Int::class.java))
                }
        }
    }
}
