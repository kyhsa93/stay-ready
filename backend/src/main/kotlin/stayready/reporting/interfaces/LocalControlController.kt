package stayready.reporting.interfaces

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.env.Environment
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.dispatch.application.command.ExecuteOperationCommandHandler
import stayready.platform.application.ApiFailure
import stayready.platform.application.GrantPageSize
import stayready.platform.application.VirtualClock
import stayready.platform.application.fieldText
import stayready.reporting.application.command.RunEvaluationCommand
import stayready.reporting.application.command.RunEvaluationCommandHandler
import stayready.reporting.application.control.LocalControls
import stayready.reporting.application.worker.WorkflowWorker
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.time.Clock
import java.time.DateTimeException
import java.time.Instant

@RestController
@ConditionalOnProperty(name = ["E2E_CONTROL_ENABLED"], havingValue = "1")
class LocalControlController(
    env: Environment,
    private val mapper: JsonMapper,
    private val evaluation: RunEvaluationCommandHandler?,
    private val controls: LocalControls,
    private val faults: LocalFaultFilter,
    private val clock: Clock,
    private val pageSize: GrantPageSize,
    private val worker: WorkflowWorker?,
    private val operations: ExecuteOperationCommandHandler?,
) {
    private val token =
        mapper
            .readTree(env.getProperty("E2E_TOKENS", "{}"))
            .get("worker")
            ?.asString()
            ?.takeIf { it.isNotBlank() }

    @PostMapping("/__control", consumes = ["application/json"])
    fun control(
        request: HttpServletRequest,
        @RequestBody body: JsonNode,
    ): Map<String, Boolean> {
        if (!InetAddress.getByName(request.remoteAddr).isLoopbackAddress) throw ApiFailure.denied()
        val header =
            request.getHeaders("Authorization").toList().singleOrNull() ?: throw ApiFailure(401, "authentication-required", "인증이 필요합니다.")
        if (token == null || header != "Bearer $token") throw ApiFailure.denied()
        try {
            require(body.fieldText("service") == "app")
            val details = body.required("details")
            require(details.isObject)
            execute(body.fieldText("action"), details)
        } catch (e: DateTimeException) {
            throw ApiFailure(400, "invalid-parameter", "제어 시각을 확인하세요.")
        } catch (e: JacksonException) {
            throw ApiFailure(400, "invalid-parameter", "제어 명령을 확인하세요.")
        } catch (e: IllegalArgumentException) {
            throw ApiFailure(400, "invalid-parameter", "제어 명령을 확인하세요.")
        }
        return mapOf("ok" to true)
    }

    private fun execute(
        action: String,
        d: JsonNode,
    ) {
        fun value(key: String) = d.fieldText(key)

        fun integer(key: String): Int {
            val number = d.required(key)
            require(number.isIntegralNumber && number.canConvertToInt())
            return number.asInt()
        }

        fun point() =
            value("point").also {
                if (action.contains("operation")) {
                    require(it in setOf("before-handoff", "after-handoff"))
                } else {
                    require(
                        it == "before-commit",
                    )
                }
            }
        when (action) {
            "run-evaluation" -> {
                requireNotNull(evaluation).execute(mapper.treeToValue(d, RunEvaluationCommand::class.java))
            }

            "set-clock" -> {
                requireNotNull(clock as? VirtualClock).set(Instant.parse(value("at")))
            }

            "pause-dispatch", "resume-dispatch" -> {
                controls.pauseDispatcher(if (d.has("kind")) value("kind") else "*", action == "pause-dispatch")
            }

            "pause-subscriber", "resume-subscriber" -> {
                require(value("subscriber") in setOf("readiness", "room-change"))
                controls.pauseSubscriber(value("subscriber"), action == "pause-subscriber")
            }

            "hold-operation" -> {
                controls.handoffs.arm(point(), value("kind"))
            }

            "await-operation-hold" -> {
                controls.handoffs.await(point(), value("operationKey"))
            }

            "release-operation" -> {
                controls.handoffs.release(point(), value("operationKey"))
            }

            "hold-next-check" -> {
                controls.checks.arm(point(), value("reservationId"))
            }

            "await-check-hold" -> {
                controls.checks.await(point(), value("checkId"))
            }

            "release-check" -> {
                controls.checks.release(point(), value("checkId"))
            }

            "hold-check-before-commit" -> {
                controls.checks.arm("before-commit", value("trigger"))
            }

            "release-check-before-commit" -> {
                controls.checks.release("before-commit", value("trigger"))
            }

            "fail-next-check" -> {
                controls.failCheck(value("trigger"))
            }

            "fail-batch-execution" -> {
                controls.failBatch(value("checkId"))
            }

            "set-grant-page-size" -> {
                pageSize.limit = integer("limit")
            }

            "run-recovery-once" -> {
                requireNotNull(operations).execute(ExecuteOperationCommand(value("operationKey"), probe = true))
            }

            "drain-work", "drain-runnable-work" -> {
                requireNotNull(worker).drain(action == "drain-runnable-work")
            }

            "drop-response-after-commit" -> {
                require(value("method") in setOf("POST", "PUT"))
                faults.inject(value("method"), value("path"), action)
            }

            "fail-next-webhook" -> {
                require(value("producer") in setOf("access", "messaging", "pms", "housekeeping"))
                val failure = value("failure")
                require(failure in setOf("inbox-storage", "rate-limit", "drop-ack-after-inbox-commit"))
                faults
                    .inject(
                        "POST",
                        "/api/v1/webhooks/" + value("producer"),
                        failure,
                        if (d.has("retryAfterSeconds")) integer("retryAfterSeconds") else 10,
                    )
            }

            else -> {
                throw IllegalArgumentException()
            }
        }
    }
}
