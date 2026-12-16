package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.EventStore
import stayready.platform.application.fieldText
import stayready.platform.application.version
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ConsumeFinalCheckService(
    private val events: EventStore,
    private val mapper: JsonMapper,
    private val apply: ApplyFinalCheckService,
    private val clock: Clock,
) {
    fun runNext() =
        events.consumeReadiness("ReadinessCheckCompleted", clock.instant()) { event ->
            val data = mapper.readTree(event.json).required("data")
            apply.execute(
                ApplyFinalCheckCommand(
                    event.propertyId,
                    data.fieldText("reservationId"),
                    data.fieldText("checkId"),
                    requireNotNull(data.version("checkGeneration")),
                    requireNotNull(data.version("assignmentVersion")),
                    data.fieldText("noticeId"),
                    data.fieldText("readiness"),
                    data.required("reasonCodes").toList().map { it.asString() },
                    Instant.parse(data.fieldText("checkedAt")),
                ),
            )
        }
}
