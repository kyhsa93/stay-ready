package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import stayready.change.application.query.GetRoomChangeQuery
import stayready.change.application.query.GetRoomChangeResult
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.security.application.AccessScope

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ChangeDetailController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/properties/{propertyId}/room-changes/{changeId}")
    fun detail(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
        @PathVariable changeId: String,
    ): GetRoomChangeResult = queryBus.execute(GetRoomChangeQuery(scope, propertyId, changeId))
}
