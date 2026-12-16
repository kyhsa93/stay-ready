package stayready.change.infrastructure.persistence

import stayready.change.domain.Approval
import stayready.change.domain.ChangeStage
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomProposal

internal object RoomChangeMapper {
    fun toEntity(approval: Approval) =
        ApprovalEntity().apply {
            proposalId = approval.proposalId
            actor = approval.actor
            at = approval.at
        }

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
                proposals.map {
                    RoomProposal(it.id, it.room, it.version, it.checkIn, it.checkOut, it.proposedAt, it.label, it.status, it.reason)
                },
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
            for (proposal in change.proposals) {
                val child = RoomProposalEntity()
                child.change = this
                child.id = proposal.id
                child.room = proposal.room
                child.label = proposal.label
                child.version = proposal.version
                child.checkIn = proposal.checkIn
                child.checkOut = proposal.checkOut
                child.proposedAt = proposal.proposedAt
                child.status = proposal.status
                child.reason = proposal.invalidationReason
                proposals.add(child)
            }
        }
}
