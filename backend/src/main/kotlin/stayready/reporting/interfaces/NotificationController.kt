package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestAttribute
import org.springframework.web.bind.annotation.RestController
import stayready.reporting.application.query.ListNotificationsQuery
import stayready.reporting.application.query.ListNotificationsResult
import stayready.shared.cqrs.application.QueryBus
import stayready.shared.security.application.AccessScope

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class NotificationController(
    private val queryBus: QueryBus,
) {
    @GetMapping("/api/v1/properties/{propertyId}/notifications")
    fun listNotifications(
        @RequestAttribute("accessScope") scope: AccessScope,
        @PathVariable propertyId: String,
    ): ListNotificationsResult = queryBus.execute(ListNotificationsQuery(scope, propertyId))
}
