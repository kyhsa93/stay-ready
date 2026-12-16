package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import stayready.reporting.application.query.ListPropertiesQuery
import stayready.reporting.application.query.ListPropertiesQueryHandler
import stayready.reporting.application.query.ListPropertiesResult

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PropertyController(
    private val listing: ListPropertiesQueryHandler,
) {
    @GetMapping("/api/v1/properties")
    fun properties(
        @RequestAttribute("accessScope") scope: AccessScope,
        @RequestParam cursor: String?,
        @RequestParam limit: String?,
    ): ListPropertiesResult {
        val size = if (limit == null) 50 else limit.toIntOrNull() ?: throw ApiFailure(400, "invalid-parameter", "limit을 확인하세요.")
        return listing.execute(ListPropertiesQuery(scope, cursor, size))
    }
}
