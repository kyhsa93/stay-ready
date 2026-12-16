package stayready.platform.infrastructure

import org.springframework.stereotype.Component
import stayready.platform.application.GrantPageSize
import stayready.platform.application.GrantRecord
import stayready.platform.application.GrantSource
import stayready.platform.application.ServiceClient
import stayready.platform.application.Snapshot
import stayready.platform.application.fieldText
import stayready.platform.application.snapshot
import stayready.platform.application.version
import tools.jackson.databind.json.JsonMapper

@Component
class HttpGrantSource(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
    private val pageSize: GrantPageSize,
) : GrantSource {
    override fun grants(
        propertyId: String,
        reservationId: String,
        assignmentVersion: Long?,
    ): Snapshot<GrantRecord> {
        require(reservationId.isNotBlank() && (assignmentVersion == null || assignmentVersion >= 0))
        val query =
            buildMap {
                put("reservationId", reservationId)
                if (assignmentVersion != null) put("assignmentVersion", assignmentVersion.toString())
                put("limit", pageSize.limit.toString())
            }
        return client.snapshot(mapper, "access", propertyId, listOf("grants"), query) {
            val version = requireNotNull(it.version("assignmentVersion"))
            require(assignmentVersion == null || version == assignmentVersion)
            val status = it.fieldText("status")
            require(status == "active" || status == "revoked")
            GrantRecord(it.fieldText("grantId"), it.fieldText("roomId"), version, status)
        }
    }
}
