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
    confirmedAssignmentVersion: Long?,
    noticeId: String?,
    lastAppliedGeneration: Long,
    val version: Long?,
    val createdAt: Instant,
    updatedAt: Instant,
    proposals: List<RoomProposal>,
) {
    internal data class Transition(
        val at: Instant,
        val kind: String,
        val result: String,
        val reason: String?,
        val operationKey: String?,
    )

    private val pending = mutableListOf<Transition>()
    internal val transitions: List<Transition> get() = pending.toList()

    private fun changed(
        reason: String? = blockedReason,
        operationKey: String? = null,
    ) {
        pending.add(Transition(updatedAt, "room-change", stage.code, reason, operationKey))
    }

    private fun proposed(
        result: String,
        reason: String?,
        operationKey: String? = null,
    ) {
        pending.add(Transition(updatedAt, "room-proposal", result, reason, operationKey))
    }

    private fun proposalChanged(proposal: RoomProposal) {
        proposed(proposal.status, listOfNotNull(proposal.id, proposal.invalidationReason).joinToString(" "))
    }

    private val children = proposals.toMutableList()
    val proposals: List<RoomProposal> get() = children.toList()
    var lastAppliedGeneration = lastAppliedGeneration
        private set
    var noticeId = noticeId
        private set
    var confirmedAssignmentVersion = confirmedAssignmentVersion
        private set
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

    var newApproval: Approval? = null
        private set

    fun approve(
        approval: Approval,
        local: StayRequest,
        version: Long,
        cancelled: Boolean,
        evidence: ApprovalEvidence?,
    ): Refusal? {
        val proposal = children.single { it.id == approval.proposalId }
        if (children.any { it.status == "approved" }) return Refusal.CONFLICT
        if (proposal.status != "pending") {
            return Refusal.entries.find { it.code == proposal.invalidationReason } ?: Refusal.UNAVAILABLE
        }
        val reviewable = stage == ChangeStage.REVIEW || (stage == ChangeStage.BLOCKED && blockedReason == "candidate-source-unknown")
        val refusal =
            when {
                cancelled || stage == ChangeStage.CANCELLED -> Refusal.CANCELLED
                !reviewable -> return Refusal.CONFLICT
                version != proposal.version || local.checkIn != proposal.checkIn || local.checkOut != proposal.checkOut -> Refusal.CHANGED
                evidence == null -> Refusal.UNKNOWN
                else -> evidence.refusal(proposal, local, approval.at)
            }
        if (refusal == Refusal.UNKNOWN) return refusal
        updatedAt = approval.at
        if (refusal != null) {
            children.replaceAll { if (it.id == proposal.id) it.invalidate(refusal.code) else it }
            proposalChanged(children.single { it.id == proposal.id })
            return refusal
        }
        val before = proposals
        children.replaceAll {
            when {
                it.id == proposal.id -> it.copy(status = "approved")
                it.status == "pending" -> it.invalidate(Refusal.CONFLICT.code)
                else -> it
            }
        }
        stage = ChangeStage.AWAITING_CONFIRMATIONS
        blockedReason = null
        newApproval = approval
        children.filterNot(before::contains).forEach(::proposalChanged)
        return null
    }

    val awaitingAssignment: String?
        get() =
            if (stage == ChangeStage.AWAITING_CONFIRMATIONS && confirmedAssignmentVersion == null) {
                children.singleOrNull { it.status == "approved" }?.id
            } else {
                null
            }

    fun resolveAssignment(
        proposalId: String,
        result: AssignmentResult,
        at: Instant,
        operationKey: String,
        reason: String?,
    ): Boolean {
        if (awaitingAssignment != proposalId) return false
        when (result) {
            is AssignmentResult.Confirmed -> {
                confirmedAssignmentVersion = result.version
            }

            is AssignmentResult.Held -> {
                blockedReason = result.reason
                stage = ChangeStage.BLOCKED
            }

            AssignmentResult.Conflict -> {
                children.replaceAll {
                    if (it.id == proposalId) it.copy(status = "superseded", invalidationReason = "operation-conflict") else it
                }
                stage = ChangeStage.REVIEW
            }
        }
        updatedAt = at
        if (result == AssignmentResult.Conflict) {
            proposed("superseded", reason, operationKey)
        } else {
            changed(
                blockedReason ?: reason,
                operationKey,
            )
        }
        return true
    }

    fun prepareAccess(
        review: GrantReview,
        at: Instant,
    ): Boolean {
        if (stage != ChangeStage.AWAITING_CONFIRMATIONS || review.alreadyIssued || !review.confirmed) return false
        if (review.changeId != id || review.property != property || review.reservation != reservation) return false
        if (confirmedAssignmentVersion != review.version ||
            children.none { it.status == "approved" && it.room == review.room }
        ) {
            return false
        }
        stage = ChangeStage.PREPARING_ACCESS
        updatedAt = at
        changed()
        return true
    }

    fun failAccess(
        version: Long,
        room: String,
        reason: String,
        at: Instant,
    ): Boolean {
        if (stage != ChangeStage.PREPARING_ACCESS || version != confirmedAssignmentVersion) return false
        if (children.none { it.status == "approved" && it.room == room }) return false
        stage = ChangeStage.BLOCKED
        blockedReason = reason
        updatedAt = at
        changed()
        return true
    }

    private fun matches(review: GrantReview) =
        review.changeId == id && review.property == property &&
            review.reservation == reservation && review.version == confirmedAssignmentVersion &&
            children.any { it.status == "approved" && it.room == review.room }

    fun dispatchNotice(
        review: GrantReview,
        at: Instant,
    ): Boolean {
        if (stage != ChangeStage.PREPARING_ACCESS || !matches(review)) return false
        stage = ChangeStage.DISPATCHING_NOTICE
        updatedAt = at
        changed()
        return true
    }

    fun finishNotice(
        review: GrantReview,
        dispatchedId: String?,
        failure: String?,
        at: Instant,
    ): Boolean {
        if (stage != ChangeStage.DISPATCHING_NOTICE || !matches(review)) return false
        if (failure == null) {
            require(!dispatchedId.isNullOrBlank())
            noticeId = dispatchedId
            stage = ChangeStage.RECHECKING
        } else {
            stage = ChangeStage.BLOCKED
            blockedReason = failure
        }
        updatedAt = at
        changed()
        return true
    }

    private val waitingForCheck: Boolean
        get() =
            noticeId != null && (
                stage == ChangeStage.RECHECKING ||
                    (stage == ChangeStage.BLOCKED && blockedReason != "assignment-superseded")
            )

    fun applyFinalCheck(
        assignment: Long,
        notice: String,
        generation: Long,
        verdict: String,
        reasons: List<String>,
        at: Instant,
    ): Boolean {
        if (!waitingForCheck || assignment != confirmedAssignmentVersion || notice != noticeId ||
            generation <= lastAppliedGeneration
        ) {
            return false
        }
        when (verdict) {
            "ready" -> {
                if (reasons.isNotEmpty()) return false
                stage = ChangeStage.COMPLETED
                blockedReason = null
            }

            "not-ready" -> {
                blockedReason = reasons.firstOrNull() ?: return false
                stage = ChangeStage.BLOCKED
            }

            else -> {
                return false
            }
        }
        lastAppliedGeneration = generation
        updatedAt = at
        changed()
        return true
    }

    fun checkAssignment(
        basis: AssignmentBasis,
        at: Instant,
    ): Boolean {
        val confirmed = confirmedAssignmentVersion ?: return false
        val active = stage in setOf(ChangeStage.AWAITING_CONFIRMATIONS, ChangeStage.PREPARING_ACCESS, ChangeStage.DISPATCHING_NOTICE)
        if ((!active && !waitingForCheck) ||
            basis.version == null ||
            basis.version < confirmed ||
            basis.cancelled
        ) {
            return false
        }
        if (basis.samePeriod && basis.version == confirmed &&
            children.any { it.status == "approved" && it.room == basis.room }
        ) {
            return false
        }
        blockedReason = "assignment-superseded"
        stage = ChangeStage.BLOCKED
        updatedAt = at
        changed()
        return true
    }

    fun cancel(
        at: Instant,
        repairedGeneration: Long?,
    ): Boolean {
        if (repairedGeneration != null) {
            if (stage != ChangeStage.REVIEW &&
                !(
                    stage == ChangeStage.BLOCKED &&
                        blockedReason in setOf("no-eligible-room", "candidate-source-unknown")
                )
            ) {
                return false
            }
            if (children.any { it.status == "approved" } || confirmedAssignmentVersion != null) return false
            lastAppliedGeneration = repairedGeneration
        }
        if (stage == ChangeStage.COMPLETED || stage == ChangeStage.CANCELLED) return false
        val reason = if (repairedGeneration == null) "reservation-cancelled" else "original-room-restored"
        children.replaceAll { if (it.status == "pending") it.invalidate(reason) else it }
        stage = ChangeStage.CANCELLED
        blockedReason = null
        updatedAt = at
        changed()
        return true
    }

    fun recommend(
        evidence: CandidateEvidence,
        reservationVersion: Long,
        at: Instant,
    ): ProposalPlan? {
        if (evidence.request.propertyId != property || evidence.request.currentRoomId != originalRoom) return null
        val retryable = stage == ChangeStage.BLOCKED && blockedReason in setOf("candidate-source-unknown", "no-eligible-room")
        if (stage != ChangeStage.REVIEW && !retryable) return null
        if (children.any { it.status == "approved" }) return null
        val plan = evidence.plan(reservationVersion, children.filter { it.status == "pending" }, at)
        if (plan.additions.isEmpty() && plan.invalidations.isEmpty() && plan.blockedReason == blockedReason) return null
        children.replaceAll { proposal -> plan.invalidations[proposal.id]?.let { proposal.invalidate(it) } ?: proposal }
        children.addAll(plan.additions)
        val recovered = blockedReason != null
        blockedReason = plan.blockedReason
        stage = if (blockedReason == null) ChangeStage.REVIEW else ChangeStage.BLOCKED
        updatedAt = at
        plan.invalidations.forEach { (id, reason) -> proposed("invalidated", "$id $reason") }
        plan.additions.forEach { proposed("pending", "${it.id} ${it.room}") }
        if (blockedReason != null) {
            proposed("blocked", blockedReason)
        } else if (recovered) {
            proposed("review", null)
        }
        return plan
    }

    companion object {
        fun create(
            property: String,
            reservation: String,
            problemId: String,
            room: String?,
            at: Instant,
            reason: String,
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
            emptyList(),
        ).also { it.changed(reason) }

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
            proposals: List<RoomProposal>,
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
            proposals,
        )
    }
}
