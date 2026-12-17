package stayready.shared.security.application

import org.springframework.core.env.Environment
import tools.jackson.core.StreamReadFeature
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class RuntimeSettings(
    private val env: Environment,
    private val standalone: Boolean = false,
) {
    class Limit(
        val concurrent: Int,
        val timeout: Int,
    )

    private val errors = mutableListOf<String>()

    private fun value(key: String): String? =
        try {
            env.getProperty(key)
        } catch (_: Exception) {
            errors.add("$key 치환 실패")
            ""
        }

    private fun checkKey(
        key: String,
        ok: Boolean,
        reason: String = "모드에서 허용되지 않음",
    ) {
        if (!ok) errors.add("$key $reason")
    }

    private fun number(
        key: String,
        default: Int?,
        range: IntRange,
    ): Int {
        val raw = value(key)
        if (raw == null && default != null) return default
        val n = raw?.toIntOrNull()
        checkKey(key, n != null && n in range, "정수 $range 필요")
        return n?.takeIf { it in range } ?: range.first
    }

    val source = value("STAYREADY_SECRET_SOURCE").orEmpty()
    val region = value("AWS_REGION").orEmpty()
    val secretId = value("STAYREADY_SECRET_ID").orEmpty()
    val host = value("MYSQL_HOST").orEmpty()
    val user = value("MYSQL_USER").orEmpty()
    val database = value("MYSQL_DATABASE").orEmpty()
    val port = number("MYSQL_PORT", if (standalone && host.isEmpty()) 3306 else null, 1..65535)
    val maximum = number("MYSQL_POOL_MAX_SIZE", 10, 1..Int.MAX_VALUE)
    val minimum = number("MYSQL_POOL_MIN_IDLE", maximum, 0..maximum)
    val connectionTimeout = number("MYSQL_POOL_CONNECTION_TIMEOUT_MS", 30000, 250..Int.MAX_VALUE)
    val lifetime = number("MYSQL_POOL_MAX_LIFETIME_MS", 1800000, 30000..Int.MAX_VALUE)
    private val services = listOf("pms", "housekeeping", "access", "messaging")
    val limits =
        services.associateWith {
            val prefix = "HTTP_" + it.uppercase() + "_"
            Limit(number(prefix + "MAX_CONCURRENT", 8, 1..Int.MAX_VALUE), number(prefix + "PERMIT_TIMEOUT_MS", 500, 0..Int.MAX_VALUE))
        }
    private val test = source == "test"
    private val compose = value("SIM_NETWORK") == "compose"
    val simulation = test || compose
    val control = value("E2E_CONTROL_ENABLED") == "1"
    private val workflow = value("stayready.workflow.enabled")
    val enabled = workflow?.toBooleanStrictOrNull() ?: simulation
    private val clockRaw = value("E2E_CLOCK")
    private val originRaw = value("SIM_CLOCK_ORIGIN")
    val origin =
        runCatching {
            originRaw?.let { OffsetDateTime.parse(it).also { parsed -> require(parsed.offset.totalSeconds == 0) }.toInstant() }
        }.getOrNull()
    val clock = runCatching { clockRaw?.let { OffsetDateTime.parse(it).toInstant() } }.getOrNull()
    private val urlsRaw = value("E2E_URLS")
    val urls =
        runCatching {
            val json =
                JsonMapper
                    .builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build()
                    .readTree(urlsRaw ?: "{}")
            require(json.isObject)
            json.properties().associate { (key, v) ->
                require(v.isString)
                key to v.asString()
            }
        }.getOrNull().orEmpty()

    private fun validRoutes(): Boolean {
        val names = services + "app"
        if (urls.keys != names.toSet()) return false
        return names.all { name ->
            val address = urls.getValue(name)
            if (compose) {
                address == if (name == "app") "http://backend:8080" else "http://simulator:" + (8101 + services.indexOf(name))
            } else {
                address.matches(Regex("http://127[.]0[.]0[.]1:[0-9]{1,5}")) && address.substringAfterLast(':').toInt() in 1..65535
            }
        }
    }

    fun validate(commandTest: Boolean = false): RuntimeSettings {
        checkKey("SIM_CLOCK_ORIGIN", originRaw == null || (compose && origin != null), "Compose 전용 UTC 기준 시각 필요")
        if (!standalone || host.isNotEmpty()) {
            checkKey("MYSQL_HOST", host.matches(Regex("[A-Za-z0-9._-]+")), "공백 없는 호스트 필요")
            checkKey("MYSQL_HOST", !host.equals("false", ignoreCase = true), "DB 빈을 비활성화하는 false 금지")
            checkKey("MYSQL_USER", user.isNotEmpty() && user.none { it.isWhitespace() }, "공백 없는 사용자 필요")
            checkKey("MYSQL_DATABASE", database.matches(Regex("[A-Za-z0-9_-]+")), "영숫자, _, - 필요")
        }
        if (!standalone) {
            checkKey("STAYREADY_SECRET_SOURCE", source in setOf("localstack", "aws") || (test && commandTest), "명시적 모드 필요")
            checkKey("SIM_NETWORK", value("SIM_NETWORK") == null || (compose && source == "localstack"))
            if (test) {
                checkKey("MYSQL_HOST", host in setOf("localhost", "127.0.0.1"))
                checkKey("MYSQL_PWD", !value("MYSQL_PWD").isNullOrBlank(), "비밀번호 필요")
            } else {
                checkKey("AWS_REGION", region.matches(Regex("[a-z]{2}(-[a-z]+)+-[0-9]+")), "리전 형식 오류")
                checkKey("STAYREADY_SECRET_ID", secretId.isNotBlank(), "식별자 필요")
                for (key in listOf(
                    "AWS_ENDPOINT_URL",
                    "AWS_ENDPOINT_URL_SECRETS_MANAGER",
                    "AWS_ENDPOINT_URL_SECRETSMANAGER",
                    "MYSQL_PWD",
                    "E2E_TOKENS",
                )) {
                    checkKey(key, !env.containsProperty(key))
                }
            }
            if (compose) {
                checkKey("MYSQL_HOST", host == "database", "database 필요")
                checkKey("MYSQL_PORT", port == 3306, "3306 필요")
            }
            checkKey("E2E_CLOCK", if (simulation) clock != null else clockRaw == null, "모의 모드만 오프셋 포함 시각 필요")
            checkKey("E2E_URLS", if (simulation) validRoutes() else urlsRaw == null, "모의 모드별 내부 주소 5개 필요")
            checkKey("E2E_CONTROL_ENABLED", value("E2E_CONTROL_ENABLED") in listOf(null, "0") || (test && control), "0 또는 테스트 전용 1 필요")
            checkKey(
                "stayready.workflow.enabled",
                workflow == null || workflow == "false" || (simulation && workflow == "true"),
                "모의 연동만 true 허용, 그 외 false 필요",
            )
        }
        require(errors.isEmpty()) { errors.joinToString() }
        return this
    }

    companion object {
        fun from(env: Environment): RuntimeSettings =
            env.getProperty("stayready.runtime", RuntimeSettings::class.java) ?: RuntimeSettings(env, true).validate()
    }
}
