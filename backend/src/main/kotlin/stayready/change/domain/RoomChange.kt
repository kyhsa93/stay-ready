package stayready.change.domain

import java.time.Instant
import java.util.UUID

enum class ChangeStage(
    val code: String,
) {
    REVIEW("review"),
    AWAITING_CONFIRMATIONS("awaiting-confirmations"),
    PREPARING_ACCESS("preparing-access"),
    DISPATCHING_NOTICE("dispatching-notice"),
    RECHECKING("rechecking"),
    COMPLETED("completed"),
    BLOCKED("blocked"),
    CANCELLED("cancelled"),
}

class RoomChange private constructor(
    val id: String,
    val property: String,
    val reservation: String,
    val problemId: String,
    val originalRoom: String?,
    stage: ChangeStage,
    blockedReason: String?,
    val confirmedAssignmentVersion: Long?,
    val noticeId: String?,
    val lastAppliedGeneration: Long,
    val version: Long?,
    val createdAt: Instant,
    updatedAt: Instant,
) {
    var stage = stage
        private set
    var blockedReason = blockedReason
        private set
    var updatedAt = updatedAt
        private set

    init {
        require(listOf(id, property, reservation, problemId).none { it.isBlank() })
        require(originalRoom == null || originalRoom.isNotBlank())
        require((stage == ChangeStage.BLOCKED) == (blockedReason != null))
        require(lastAppliedGeneration >= 0 && (version == null || version >= 0))
        require(confirmedAssignmentVersion == null || confirmedAssignmentVersion >= 0)
    }

    fun cancel(at: Instant): Boolean {
        if (stage == ChangeStage.COMPLETED || stage == ChangeStage.CANCELLED) return false
        stage = ChangeStage.CANCELLED
        blockedReason = null
        updatedAt = at
        return true
    }

    companion object {
        fun create(
            property: String,
            reservation: String,
            problemId: String,
            room: String?,
            at: Instant,
        ) = RoomChange(
            UUID.randomUUID().toString().replace("-", ""),
            property,
            reservation,
            problemId,
            room,
            ChangeStage.REVIEW,
            null,
            null,
            null,
            0,
            null,
            at,
            at,
        )

        internal fun restore(
            id: String,
            property: String,
            reservation: String,
            problemId: String,
            originalRoom: String?,
            stage: ChangeStage,
            blockedReason: String?,
            confirmedAssignmentVersion: Long?,
            noticeId: String?,
            lastAppliedGeneration: Long,
            version: Long,
            createdAt: Instant,
            updatedAt: Instant,
        ) = RoomChange(
            id,
            property,
            reservation,
            problemId,
            originalRoom,
            stage,
            blockedReason,
            confirmedAssignmentVersion,
            noticeId,
            lastAppliedGeneration,
            version,
            createdAt,
            updatedAt,
        )
    }
}
