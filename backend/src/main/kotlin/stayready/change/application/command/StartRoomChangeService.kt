package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.EventStore
import stayready.platform.application.fieldText
import stayready.platform.application.version
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class StartRoomChangeService(
    private val create: CreateRoomChangeService,
    private val events: EventStore,
    private val mapper: JsonMapper,
    private val clock: Clock,
) {
    fun runNext(): Boolean =
        events.consumeReadiness("AssignmentProblemIdentified", clock.instant()) { event ->
            val data = mapper.readTree(event.json).required("data")
            val request =
                CreateRoomChangeCommand(
                    event.propertyId,
                    data.fieldText("reservationId"),
                    requireNotNull(data.version("reservationVersion")),
                    data.fieldText("problemId"),
                    data.required("roomId").takeUnless { it.isNull }?.asString(),
                    data.fieldText("reasonCode"),
                )
            create.execute(request)
        }
}
