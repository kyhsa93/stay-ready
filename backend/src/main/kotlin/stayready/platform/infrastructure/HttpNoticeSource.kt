package stayready.platform.infrastructure

import org.springframework.stereotype.Component
import stayready.platform.application.NoticeRecord
import stayready.platform.application.NoticeSource
import stayready.platform.application.ServiceClient
import stayready.platform.application.Snapshot
import stayready.platform.application.fieldText
import stayready.platform.application.snapshot
import stayready.platform.application.version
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
