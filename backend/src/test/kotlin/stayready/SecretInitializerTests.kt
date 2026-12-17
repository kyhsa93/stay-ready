package stayready

import org.springframework.context.support.GenericApplicationContext
import org.springframework.mock.env.MockEnvironment
import stayready.shared.security.infrastructure.SecretInitializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecretInitializerTests {
    private val loader = SecretInitializer()
    private val env =
        MockEnvironment()
            .withProperty("STAYREADY_SECRET_SOURCE", "localstack")
            .withProperty("AWS_REGION", "ap-northeast-2")
            .withProperty("STAYREADY_SECRET_ID", "local")
            .withProperty("MYSQL_HOST", "database")
            .withProperty("MYSQL_PORT", "3306")
            .withProperty("MYSQL_DATABASE", "mock")
            .withProperty("MYSQL_USER", "mock")
    private val raw = """{"dbPassword":"mock-private","tokens":{"both":"mock-op"}}"""

    @Test
    fun once() {
        var calls = 0
        loader.install(env) { source, region, id ->
            assertEquals("localstack", source)
            assertEquals("ap-northeast-2", region)
            assertEquals("local", id)
            calls++
            raw
        }
        repeat(3) {
            assertEquals("mock-private", env.getProperty("MYSQL_PWD"))
            assertEquals("""{"both":"mock-op"}""", env.getProperty("E2E_TOKENS"))
        }
        assertEquals(1, calls)
    }

    @Test
    fun rejectInvalid() {
        for (bad in listOf(
            raw.dropLast(1),
            raw + raw,
            raw.replace("mock-op", " "),
            raw.replace("both", "other"),
            raw.replace("mock-op\"", "mock-op\",\"worker\":\"mock-op\""),
            raw.replace("mock-op\"", "mock-op\",\"both\":\"x\""),
        )) {
            val failure = assertFailsWith<IllegalStateException> { loader.install(env) { _, _, _ -> bad } }
            assertFalse(failure.stackTraceToString().contains("mock-"))
        }
        val failure = assertFailsWith<IllegalStateException> { loader.install(env) { _, _, _ -> error("mock-private") } }
        assertFalse(failure.stackTraceToString().contains("mock-private"))
    }

    @Test
    fun rejectMissingTokens() {
        env
            .withProperty("SIM_NETWORK", "compose")
            .withProperty("E2E_CLOCK", "2026-12-16T15:30:00+09:00")
            .withProperty(
                "E2E_URLS",
                """{"pms":"http://simulator:8101","housekeeping":"http://simulator:8102","access":"http://simulator:8103","messaging":"http://simulator:8104","app":"http://backend:8080"}""",
            )
        assertFailsWith<IllegalStateException> { loader.install(env) { _, _, _ -> raw } }

        assertFailsWith<IllegalStateException> { loader.install(env) { _, _, _ -> raw.replace("mock-op\"", "mock-op\",\"worker\":\"w\"") } }
    }

    @Test
    fun rejectImplicitTestMode() {
        for (source in listOf("", "test")) {
            env.withProperty("STAYREADY_SECRET_SOURCE", source)
            assertFailsWith<IllegalArgumentException> { loader.install(env) { _, _, _ -> error("unexpected") } }
        }
    }

    @Test
    fun failsBeforeContextRefresh() {
        GenericApplicationContext().use { context ->
            context.environment = env.withProperty("MYSQL_PORT", "private-input").withProperty("E2E_CLOCK", "private-clock")
            val failure = assertFailsWith<IllegalArgumentException> { loader.initialize(context) }
            assertTrue(failure.message.orEmpty().contains("MYSQL_PORT"))
            assertTrue(failure.message.orEmpty().contains("E2E_CLOCK"))
            assertFalse(failure.stackTraceToString().contains("private-"))
            assertFalse(context.isActive)
        }
    }
}
