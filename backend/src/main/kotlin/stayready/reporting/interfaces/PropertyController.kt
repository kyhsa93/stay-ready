package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import stayready.reporting.application.query.ListPropertiesQuery
import stayready.reporting.application.query.ListPropertiesResult
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PropertyController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/properties")
    fun properties(
        @RequestAttribute("accessScope") scope: AccessScope,
        @RequestParam cursor: String?,
        @RequestParam limit: String?,
    ): ListPropertiesResult {
        val size = if (limit == null) 50 else limit.toIntOrNull() ?: throw ApiFailure(400, "invalid-parameter", "limit을 확인하세요.")
        return queryBus.execute(ListPropertiesQuery(scope, cursor, size))
    }
}
