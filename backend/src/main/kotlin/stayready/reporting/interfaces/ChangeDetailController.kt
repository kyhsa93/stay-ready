package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import stayready.reporting.application.query.ChangeDetail
import stayready.reporting.application.query.ChangeDetails

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ChangeDetailController(
    private val details: ChangeDetails,
) {
    @GetMapping("/api/v1/properties/{propertyId}/room-changes/{changeId}")
    fun detail(
        @PathVariable propertyId: String,
        @PathVariable changeId: String,
    ): ChangeDetail = details.find(propertyId, changeId)
}
