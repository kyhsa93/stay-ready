package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import stayready.platform.application.AccessScope
import stayready.platform.application.bus.QueryBus
import stayready.readiness.application.query.GetReadinessSummaryQuery

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReadinessSummaryController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/properties/{propertyId}/readiness-summary")
    fun summary(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
    ) = queryBus.execute(GetReadinessSummaryQuery(scope, propertyId))
}
