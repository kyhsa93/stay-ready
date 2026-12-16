package stayready.change.infrastructure.persistence

import stayready.change.domain.ChangeStage
import stayready.change.domain.RoomChange

internal object RoomChangeMapper {
    fun toDomain(entity: RoomChangeEntity): RoomChange =
        with(entity) {
            RoomChange.restore(
                id,
                property,
                reservation,
                problemId,
                originalRoom,
                ChangeStage.entries.single { it.code == stage },
                blockedReason,
                confirmedAssignmentVersion,
                noticeId,
                lastAppliedGeneration,
                requireNotNull(version),
                createdAt,
                updatedAt,
            )
        }

    fun toEntity(change: RoomChange) =
        RoomChangeEntity().apply {
            id = change.id
            property = change.property
            reservation = change.reservation
            problemId = change.problemId
            originalRoom = change.originalRoom
            stage = change.stage.code
            blockedReason = change.blockedReason
            confirmedAssignmentVersion = change.confirmedAssignmentVersion
            noticeId = change.noticeId
            lastAppliedGeneration = change.lastAppliedGeneration
            version = change.version
            createdAt = change.createdAt
            updatedAt = change.updatedAt
        }
}
