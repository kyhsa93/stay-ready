package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import stayready.readiness.application.query.GetArrivalQuery
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.security.application.AccessScope

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ArrivalDetailController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/properties/{propertyId}/arrivals/{reservationId}")
    fun detail(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable reservationId: String,
    ) = queryBus.execute(GetArrivalQuery(scope, propertyId, reservationId))
}
