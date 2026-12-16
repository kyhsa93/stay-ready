package stayready.reporting.interfaces

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper
import stayready.reporting.application.worker.WorkflowWorker
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Component
@ConditionalOnProperty(name = ["E2E_CONTROL_ENABLED"], havingValue = "1")
class LocalFaultFilter(
    private val worker: WorkflowWorker?,
) : OncePerRequestFilter() {
    private data class Fault(
        val failure: String,
        val retry: Int,
    )

    private val faults = ConcurrentHashMap<String, Fault>()

    fun inject(
        method: String,
        path: String,
        failure: String,
        retry: Int = 10,
    ) {
        require(path.startsWith("/api/v1/") && retry >= 0)
        faults["$method $path"] = Fault(failure, retry)
    }

    override fun shouldNotFilter(request: HttpServletRequest) =
        request.method !in setOf("POST", "PUT") || !request.requestURI.startsWith("/api/v1/")

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val fault = faults.remove(request.method + " " + request.requestURI)
        when (fault?.failure) {
            "rate-limit" -> {
                response.setHeader("Retry-After", fault.retry.toString())
                reject(response, 429)
                return
            }

            "inbox-storage" -> {
                reject(response, 503)
                return
            }
        }
        val target = if (fault == null) response else ContentCachingResponseWrapper(response)
        chain.doFilter(request, target)
        if (target.status in 200..299) {
            worker?.activate()
            when (fault?.failure) {
                "drop-response-after-commit" -> TimeUnit.SECONDS.sleep(9)
                "drop-ack-after-inbox-commit" -> TimeUnit.SECONDS.sleep(3)
            }
        }
        if (target is ContentCachingResponseWrapper) target.copyBodyToResponse()
    }

    private fun reject(
        response: HttpServletResponse,
        status: Int,
    ) {
        response.status = status
        response.contentType = "application/json"
        response.writer.write("""{"code":"service-unavailable","message":"Injected failure"}""")
    }
}
