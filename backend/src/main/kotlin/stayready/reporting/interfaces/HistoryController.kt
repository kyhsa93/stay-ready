package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import stayready.reporting.application.query.ListHistoryQuery
import stayready.reporting.application.query.ListHistoryResult
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.security.application.AccessScope
import stayready.shared.security.application.ApiFailure

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class HistoryController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/properties/{propertyId}/reservations/{reservationId}/history")
    fun listHistory(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable reservationId: String,
        @RequestParam cursor: String?,
        @RequestParam limit: String?,
    ): ListHistoryResult {
        val size = if (limit == null) 50 else limit.toIntOrNull() ?: throw ApiFailure(400, "invalid-parameter", "limit을 확인하세요.")
        return queryBus.execute(ListHistoryQuery(scope, propertyId, reservationId, cursor, size))
    }
}
