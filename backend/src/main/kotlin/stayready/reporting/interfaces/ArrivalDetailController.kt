package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import stayready.reporting.application.query.ArrivalDetails

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ArrivalDetailController(
    private val details: ArrivalDetails,
) {
    @GetMapping("/api/v1/properties/{propertyId}/arrivals/{reservationId}")
    fun detail(
        @PathVariable propertyId: String,
        @PathVariable reservationId: String,
    ) = details.find(propertyId, reservationId)
}
