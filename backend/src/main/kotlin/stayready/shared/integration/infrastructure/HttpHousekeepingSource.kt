package stayready.shared.integration.infrastructure

import org.springframework.stereotype.Component
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.decode
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.version
import stayready.shared.integration.application.HousekeepingRecord
import stayready.shared.integration.application.HousekeepingSource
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
