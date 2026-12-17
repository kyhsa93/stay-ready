package stayready.shared.integration.application

import stayready.shared.http.application.Snapshot
import java.time.Instant

data class NoticeRecord(
    val operationKey: String,
    val roomId: String,
    val assignmentVersion: Long,
    val status: String,
    val noticeId: String? = null,
    val dispatchedAt: Instant? = null,
    val retryable: Boolean? = null,
)

fun interface NoticeSource {
    fun notices(
        propertyId: String,
        reservationId: String,
        assignmentVersion: Long,
    ): Snapshot<NoticeRecord>
}
