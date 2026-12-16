package stayready.change.application.query

import stayready.change.domain.StayRequest

data class ProposalBasis(
    val changeId: String,
    val reservation: String,
    val version: Long,
    val arrivalRevision: Long,
    val changeRevision: Long,
    val request: StayRequest,
    val blockedReason: String?,
    val pending: Boolean,
)
