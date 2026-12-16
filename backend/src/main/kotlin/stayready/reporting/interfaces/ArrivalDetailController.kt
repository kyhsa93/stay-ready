package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import stayready.platform.application.AccessScope
import stayready.readiness.application.query.GetArrivalQuery
import stayready.readiness.application.query.GetArrivalQueryHandler

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ArrivalDetailController(
    private val details: GetArrivalQueryHandler,
) {
    @GetMapping("/api/v1/properties/{propertyId}/arrivals/{reservationId}")
    fun detail(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable reservationId: String,
    ) = details.execute(GetArrivalQuery(scope, propertyId, reservationId))
}
