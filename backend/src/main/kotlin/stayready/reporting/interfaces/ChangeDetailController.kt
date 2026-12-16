package stayready.reporting.interfaces

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import stayready.change.application.query.GetRoomChangeResult
import stayready.change.application.query.RoomChangeQuery

@RestController
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ChangeDetailController(
    private val details: RoomChangeQuery,
) {
    @GetMapping("/api/v1/properties/{propertyId}/room-changes/{changeId}")
    fun detail(
        @PathVariable propertyId: String,
        @PathVariable changeId: String,
    ): GetRoomChangeResult = details.find(propertyId, changeId)
}
