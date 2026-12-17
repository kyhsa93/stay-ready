package stayready.shared.security.infrastructure

import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.PropertySource
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient
import software.amazon.awssdk.services.secretsmanager.model.SecretsManagerException
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.time.Duration

class SecretInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        val env = context.environment
        if (javaClass.getResource("/stayready-unit-test.marker") != null && !env.containsProperty("STAYREADY_SECRET_SOURCE")) return
        install(env, ::fetch)
    }

    internal fun install(
        env: ConfigurableEnvironment,
        loader: (String, String, String) -> String,
    ) {
        val source = env.getProperty("STAYREADY_SECRET_SOURCE")
        val args = env.propertySources["commandLineArgs"]
        if (source == "test" && args?.getProperty("STAYREADY_SECRET_SOURCE") == "test" &&
            args.getProperty("server.address") == "127.0.0.1" && env.getProperty("server.address") == "127.0.0.1" &&
            env.getProperty("MYSQL_HOST") in setOf("localhost", "127.0.0.1")
        ) {
            return
        }
        require(source == "localstack" || source == "aws") { "STAYREADY_SECRET_SOURCE 설정 오류" }
        val region = env.getProperty("AWS_REGION")
        require(region != null && region.matches(Regex("[a-z]{2}(-[a-z]+)+-[0-9]+"))) { "AWS_REGION 설정 오류" }
        val id = env.getProperty("STAYREADY_SECRET_ID")
        require(!id.isNullOrBlank()) { "STAYREADY_SECRET_ID 설정 오류" }
        val raw =
            try {
                loader(source, region, id)
            } catch (ex: SecretsManagerException) {
                error("시크릿 조회 실패 HTTP ${ex.statusCode()}")
            } catch (_: Exception) {
                error("시크릿 조회 실패")
            }
        val values =
            try {
                decode(raw, env.containsProperty("E2E_URLS"), env.getProperty("E2E_CONTROL_ENABLED") == "1")
            } catch (_: Exception) {
                error("시크릿 형식 오류 (dbPassword, tokens)")
            }
        env.propertySources.addFirst(
            object : PropertySource<Any>("startupCredentials") {
                override fun getProperty(name: String): Any? = values[name]
            },
        )
    }

    private fun decode(
        raw: String,
        simulation: Boolean,
        control: Boolean,
    ): Map<String, String> {
        val mapper =
            JsonMapper
                .builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build()
        val root = mapper.readTree(raw)
        require(root.propertyNames() == setOf("dbPassword", "tokens"))
        val password = root.get("dbPassword")
        val tokens = root.get("tokens")
        require(password.isString && password.asString().isNotBlank() && tokens.isObject)
        val services = setOf("worker", "pms", "housekeeping", "access", "messaging")
        val allowed = services + setOf("both", "operator", "empty", "evaluator", "limited-evaluator")
        require(tokens.has("both") && (!simulation || tokens.propertyNames().containsAll(services)))
        require(!control || tokens.has("worker"))
        val seen = mutableSetOf<String>()
        for ((role, value) in tokens.properties()) {
            require(role in allowed && value.isString && value.asString().isNotBlank() && seen.add(value.asString()))
        }
        val values = mapOf("MYSQL_PWD" to password.asString(), "E2E_TOKENS" to mapper.writeValueAsString(tokens))
        require(values.values.none { it.contains("\${") })
        return values
    }

    private fun fetch(
        source: String,
        region: String,
        id: String,
    ): String {
        val builder =
            SecretsManagerClient
                .builder()
                .region(Region.of(region))
                .httpClientBuilder(
                    UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(2)).socketTimeout(Duration.ofSeconds(2)),
                ).overrideConfiguration {
                    it
                        .apiCallTimeout(Duration.ofSeconds(10))
                        .apiCallAttemptTimeout(Duration.ofSeconds(3))
                        .retryStrategy(StandardRetryStrategy.builder().maxAttempts(3).build())
                }
        if (source == "localstack") {
            builder
                .endpointOverride(URI.create("http://localstack:4566"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        }
        return builder.build().use { client -> client.getSecretValue { it.secretId(id) }.secretString() }
    }
}
