package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import stayready.platform.application.AccessScope
import stayready.platform.application.bus.QueryBus
import stayready.reporting.application.query.GetEvaluationQuery

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class EvaluationController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/evaluation-runs/{runId}")
    fun report(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable runId: String,
    ) = queryBus.execute(GetEvaluationQuery(scope, runId))
}
