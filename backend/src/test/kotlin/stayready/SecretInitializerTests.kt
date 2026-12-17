package stayready

import org.springframework.mock.env.MockEnvironment
import stayready.shared.security.infrastructure.SecretInitializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class SecretInitializerTests {
    private val loader = SecretInitializer()
    private val env =
        MockEnvironment()
            .withProperty("STAYREADY_SECRET_SOURCE", "localstack")
            .withProperty("AWS_REGION", "ap-northeast-2")
            .withProperty("STAYREADY_SECRET_ID", "local")
            .withProperty("MYSQL_PWD", "ignored")
            .withProperty("E2E_TOKENS", "{}")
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
        env.withProperty("E2E_CONTROL_ENABLED", "1")
        assertFailsWith<IllegalStateException> { loader.install(env) { _, _, _ -> raw } }
        env.withProperty("E2E_URLS", "{}")
        assertFailsWith<IllegalStateException> { loader.install(env) { _, _, _ -> raw.replace("mock-op\"", "mock-op\",\"worker\":\"w\"") } }
    }

    @Test
    fun rejectImplicitTestMode() {
        for (source in listOf("", "test")) {
            env.withProperty("STAYREADY_SECRET_SOURCE", source)
            assertFailsWith<IllegalArgumentException> { loader.install(env) { _, _, _ -> error("unexpected") } }
        }
    }
}
