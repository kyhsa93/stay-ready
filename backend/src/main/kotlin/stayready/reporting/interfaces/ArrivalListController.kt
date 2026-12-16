package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import stayready.platform.application.AccessScope
import stayready.platform.application.ApiFailure
import stayready.readiness.application.query.ListArrivalsQuery
import stayready.readiness.application.query.ListArrivalsQueryHandler
import stayready.readiness.application.query.ListArrivalsResult

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ArrivalListController(
    private val listing: ListArrivalsQueryHandler,
) {
    @GetMapping("/api/v1/properties/{propertyId}/arrivals")
    fun arrivals(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @RequestParam priority: String?,
        @RequestParam readiness: String?,
        @RequestParam cursor: String?,
        @RequestParam limit: String?,
    ): ListArrivalsResult {
        val size = if (limit == null) 50 else limit.toIntOrNull() ?: throw ApiFailure(400, "invalid-parameter", "limit을 확인하세요.")
        return listing.execute(ListArrivalsQuery(scope, propertyId, priority, readiness, cursor, size))
    }
}
