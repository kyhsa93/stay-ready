package stayready.shared.security.interfaces

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.http.server.PathContainer
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.util.ServletRequestPathUtils
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure
import tools.jackson.databind.json.JsonMapper

@Configuration(proxyBeanMethods = false)
class ApiAccess(
    env: Environment,
    mapper: JsonMapper,
) : WebMvcConfigurer,
    HandlerInterceptor {
    private val operators = setOf("operator", "both", "empty")
    private val evaluators = setOf("evaluator", "limited-evaluator")
    private val producers = setOf("pms", "housekeeping", "access", "messaging")
    private val credentials =
        buildMap {
            val config = mapper.readTree(env.getProperty("E2E_TOKENS", "{}"))
            require(config.isObject)
            val producerCount =
                if (env.getProperty("SIM_NETWORK") == "compose") {
                    env.getProperty("SIM_PROPERTY_COUNT")?.toIntOrNull()?.takeIf { it in 1..10 } ?: 1
                } else {
                    1
                }
            val producerProperties = (1..producerCount).map { "p$it" }.toSet()
            for ((actor, token) in config.properties()) {
                require(actor in operators || actor in evaluators || actor in producers || actor == "worker")
                require(token.isString && token.asString().isNotBlank())
                val properties =
                    when (actor) {
                        "both", "evaluator" -> setOf("p1", "p2")
                        "empty" -> emptySet()
                        in producers -> producerProperties
                        else -> setOf("p1")
                    }
                require(put(token.asString(), AccessScope(actor, properties)) == null)
            }
        }

    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(this).addPathPatterns("/api/**")
    }

    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        val header = request.getHeaders("Authorization").toList().singleOrNull()
        val token = header?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)
        val scope = credentials[token] ?: throw ApiFailure(401, "authentication-required", "인증이 필요합니다.")
        val path =
            ServletRequestPathUtils
                .getParsedRequestPath(request)
                .pathWithinApplication()
                .elements()
                .filterIsInstance<PathContainer.PathSegment>()
                .map { it.valueToMatch() }
        if (path.take(2) != listOf("api", "v1")) throw ApiFailure.denied()
        val permitted =
            when (path.getOrNull(2)) {
                "properties" -> {
                    path.getOrNull(3)?.let(scope::requireProperty)
                    if (path.getOrNull(4) == "readiness-checks") scope.actor == "worker" else scope.actor in operators
                }

                "evaluation-runs" -> {
                    scope.actor in evaluators
                }

                "webhooks" -> {
                    scope.actor in producers && scope.actor == path.getOrNull(3)
                }

                else -> {
                    false
                }
            }
        if (!permitted) throw ApiFailure.denied()
        request.setAttribute("accessScope", scope)
        return true
    }
}
