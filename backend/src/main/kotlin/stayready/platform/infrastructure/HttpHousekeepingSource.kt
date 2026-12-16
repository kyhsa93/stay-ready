package stayready.platform.infrastructure

import org.springframework.stereotype.Component
import stayready.platform.application.HousekeepingRecord
import stayready.platform.application.HousekeepingSource
import stayready.platform.application.ServiceClient
import stayready.platform.application.decode
import stayready.platform.application.fieldText
import stayready.platform.application.version
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@Component
class HttpHousekeepingSource(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
) : HousekeepingSource {
    override fun condition(
        propertyId: String,
        roomId: String,
    ): HousekeepingRecord? =
        client.exchange("housekeeping", propertyId, listOf("rooms", roomId, "condition"))?.decode(mapper) {
            HousekeepingRecord(
                propertyId,
                roomId,
                it.flag("cleaned"),
                it.flag("inspected"),
                it.flag("outOfService"),
                if (it.required("assigneeId").isNull) null else it.fieldText("assigneeId"),
                Instant.parse(it.fieldText("observedAt")),
                it.version("sourceVersion"),
            )
        }

    private fun JsonNode.flag(name: String): Boolean = required(name).also { require(it.isBoolean) }.asBoolean()
}
