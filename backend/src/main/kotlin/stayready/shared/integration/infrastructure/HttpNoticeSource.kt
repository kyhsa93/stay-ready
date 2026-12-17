package stayready.shared.integration.infrastructure

import org.springframework.stereotype.Component
import stayready.shared.http.application.ServiceClient
import stayready.shared.http.application.Snapshot
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.snapshot
import stayready.shared.http.application.version
import stayready.shared.integration.application.NoticeRecord
import stayready.shared.integration.application.NoticeSource
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

@Component
class HttpNoticeSource(
    private val client: ServiceClient,
    private val mapper: JsonMapper,
) : NoticeSource {
    override fun notices(
        propertyId: String,
        reservationId: String,
        assignmentVersion: Long,
    ): Snapshot<NoticeRecord> {
        require(reservationId.isNotBlank() && assignmentVersion >= 0)
        val query = mapOf("reservationId" to reservationId, "assignmentVersion" to assignmentVersion.toString())
        return client.snapshot(mapper, "messaging", propertyId, listOf("notices"), query) {
            if (it.has("assignmentVersion")) require(it.version("assignmentVersion") == assignmentVersion)
            val key = it.fieldText("operationKey")
            val room = it.fieldText("roomId")
            when (val status = it.fieldText("status")) {
                "pending" -> {
                    NoticeRecord(key, room, assignmentVersion, status)
                }

                "succeeded" -> {
                    NoticeRecord(
                        key,
                        room,
                        assignmentVersion,
                        status,
                        it.fieldText("noticeId"),
                        Instant.parse(it.fieldText("dispatchedAt")),
                    )
                }

                "failed" -> {
                    val retryable = it.required("retryable")
                    require(retryable.isBoolean)
                    NoticeRecord(key, room, assignmentVersion, status, retryable = retryable.asBoolean())
                }

                else -> {
                    throw IllegalArgumentException("지원하지 않는 안내 상태입니다.")
                }
            }
        }
    }
}
