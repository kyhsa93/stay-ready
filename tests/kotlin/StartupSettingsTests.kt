package stayready

import org.junit.jupiter.api.Test
import org.springframework.core.env.SimpleCommandLinePropertySource
import org.springframework.mock.env.MockEnvironment
import stayready.shared.security.infrastructure.SecretInitializer
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StartupSettingsTests {
    private val local =
        mapOf(
            "STAYREADY_SECRET_SOURCE" to "localstack",
            "AWS_REGION" to "ap-northeast-2",
            "STAYREADY_SECRET_ID" to "mock-private-id",
            "MYSQL_HOST" to "database",
            "MYSQL_PORT" to "3306",
            "MYSQL_USER" to "stayready",
            "MYSQL_DATABASE" to "stayready",
        )
    private val urls =
        """{"pms":"http://simulator:8101","housekeeping":"http://simulator:8102","access":"http://simulator:8103","messaging":"http://simulator:8104","app":"http://backend:8080"}"""
    private val simulation =
        local +
            mapOf(
                "SIM_NETWORK" to "compose",
                "E2E_CLOCK" to "2026-12-16T15:30:00+09:00",
                "E2E_URLS" to urls,
            )
    private val tokens =
        """{"both":"mock-private-b","worker":"mock-private-w","access":"mock-private-a","pms":"mock-private-p","messaging":"mock-private-m","housekeeping":"mock-private-h"}"""
    private val valid = """{"dbPassword":"mock-private-db","tokens":$tokens}"""

    private fun verify(
        settings: Map<String, String>,
        vararg errors: String,
        secret: String = valid,
        calls: Int = if (errors.isEmpty()) 1 else 0,
        command: Boolean = false,
    ) {
        val env = MockEnvironment()
        settings.forEach { (key, value) -> env.setProperty(key, value) }
        if (command) {
            env.propertySources.addFirst(
                SimpleCommandLinePropertySource("--STAYREADY_SECRET_SOURCE=test", "--server.address=127.0.0.1"),
            )
        }
        var count = 0
        val install = {
            SecretInitializer().install(env) { _, _, _ ->
                count++
                secret
            }
        }
        if (errors.isEmpty()) {
            install()
        } else {
            val failure = assertFails { install() }
            assertFalse(failure.stackTraceToString().contains("mock-private"))
            for (key in errors) {
                assertTrue(failure.message.orEmpty().contains(key), "오류 키 누락 $key")
            }
        }
        assertEquals(calls, count)
    }

    @Test
    fun collectInvalidKeysBeforeLookup() {
        val bad =
            mapOf(
                "AWS_REGION" to "mock-private-region",
                "STAYREADY_SECRET_ID" to " ",
                "MYSQL_HOST" to "mock-private host",
                "MYSQL_PORT" to "65536",
                "MYSQL_USER" to "",
                "MYSQL_DATABASE" to "mock-private/name",
                "MYSQL_POOL_CONNECTION_TIMEOUT_MS" to "249",
                "MYSQL_POOL_MAX_LIFETIME_MS" to "29999",
                "HTTP_PMS_MAX_CONCURRENT" to "0",
                "HTTP_ACCESS_PERMIT_TIMEOUT_MS" to "-1",
                "stayready.workflow.enabled" to "on",
                "E2E_CONTROL_ENABLED" to "yes",
            )
        verify(local + bad, *bad.keys.toTypedArray())
    }

    @Test
    fun missingAndContradictorySettings() {
        local.keys.forEach { verify(local - it, it) }
        verify(local + ("MYSQL_PORT" to "0"), "MYSQL_PORT")
        verify(local + ("MYSQL_POOL_MAX_SIZE" to " "), "MYSQL_POOL_MAX_SIZE")
        verify(local + ("MYSQL_POOL_MAX_SIZE" to "1") + ("MYSQL_POOL_MIN_IDLE" to "2"), "MYSQL_POOL_MIN_IDLE")
        verify(local + ("HTTP_MESSAGING_MAX_CONCURRENT" to "2147483648"), "HTTP_MESSAGING_MAX_CONCURRENT")
        verify(local + ("HTTP_HOUSEKEEPING_PERMIT_TIMEOUT_MS" to "1.2"), "HTTP_HOUSEKEEPING_PERMIT_TIMEOUT_MS")
        verify(local + ("stayready.workflow.enabled" to "true"), "stayready.workflow.enabled")
        verify(local + ("E2E_CONTROL_ENABLED" to "1"), "E2E_CONTROL_ENABLED")
        verify(local + ("MYSQL_PWD" to "mock-private-password"), "MYSQL_PWD")
        verify(local + ("E2E_TOKENS" to tokens), "E2E_TOKENS")
        verify(local + ("AWS_ENDPOINT_URL" to "http://mock-private.invalid"), "AWS_ENDPOINT_URL")
        verify(local + ("STAYREADY_SECRET_SOURCE" to "test"), "STAYREADY_SECRET_SOURCE")
    }

    @Test
    fun simulationRequiresExactRoutesAndOffset() {
        verify(simulation - "E2E_CLOCK", "E2E_CLOCK")
        verify(simulation + ("E2E_CLOCK" to "2026-12-16T15:30:00"), "E2E_CLOCK")
        verify(simulation + ("MYSQL_PORT" to "3307"), "MYSQL_PORT")
        verify(simulation + ("E2E_CONTROL_ENABLED" to "1"), "E2E_CONTROL_ENABLED")
        verify(simulation - "E2E_URLS", "E2E_URLS")
        listOf(
            "{mock-private",
            "{}",
            urls.replace("8101", "8102"),
            urls.replace("8101", "8101/path"),
            urls.replace("simulator", "mock-private@simulator"),
            urls.replace("8101", "8101?mock-private"),
            urls.replace("8080", "8080#mock-private"),
            urls.replaceFirst("{", """{"pms":"http://simulator:8101","""),
        ).forEach { verify(simulation + ("E2E_URLS" to it), "E2E_URLS") }
    }

    @Test
    fun hostCannotDisableDatabaseBeans() {
        val aws = local + ("STAYREADY_SECRET_SOURCE" to "aws")
        for (host in listOf("false", "FaLsE")) {
            verify(aws + ("MYSQL_HOST" to host), "MYSQL_HOST")
        }
    }

    @Test
    fun validModesAndBoundaries() {
        verify(local)
        verify(simulation)
        verify(local + ("STAYREADY_SECRET_SOURCE" to "aws") + ("MYSQL_PORT" to "65535"))
        verify(
            local +
                mapOf(
                    "MYSQL_PORT" to "1",
                    "MYSQL_POOL_MAX_SIZE" to "1",
                    "MYSQL_POOL_MIN_IDLE" to "0",
                    "MYSQL_POOL_CONNECTION_TIMEOUT_MS" to "250",
                    "MYSQL_POOL_MAX_LIFETIME_MS" to "30000",
                    "HTTP_ACCESS_MAX_CONCURRENT" to "1",
                    "HTTP_ACCESS_PERMIT_TIMEOUT_MS" to "0",
                    "stayready.workflow.enabled" to "false",
                ),
        )
    }

    @Test
    fun missingWorkerRejectedAfterSingleLookup() {
        verify(simulation, "tokens", secret = valid.replace("worker", "operator"), calls = 1)
    }

    @Test
    fun loopbackTestCannotBypassValidation() {
        val e2e =
            simulation.minus(setOf("AWS_REGION", "STAYREADY_SECRET_ID", "SIM_NETWORK", "STAYREADY_SECRET_SOURCE")) +
                mapOf(
                    "E2E_URLS" to urls.replace("simulator", "127.0.0.1").replace("backend", "127.0.0.1"),
                    "MYSQL_HOST" to "127.0.0.1",
                    "MYSQL_PWD" to "mock-private-password",
                    "E2E_TOKENS" to tokens,
                    "E2E_CONTROL_ENABLED" to "1",
                )
        verify(e2e, command = true, calls = 0)
        verify(e2e + ("E2E_URLS" to urls), "E2E_URLS", command = true)
        verify(e2e + ("E2E_TOKENS" to tokens.replace("private-w", "private-b")), "E2E_TOKENS", command = true)
    }
}
