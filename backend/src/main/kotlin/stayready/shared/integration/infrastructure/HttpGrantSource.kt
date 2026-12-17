package stayready.shared.integration.infrastructure

import org.springframework.stereotype.Component
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.Snapshot
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.snapshot
import stayready.shared.http.application.version
import stayready.shared.integration.application.GrantPageSize
import stayready.shared.integration.application.GrantRecord
import stayready.shared.integration.application.GrantSource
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
