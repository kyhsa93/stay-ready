package stayready.change.application.command

import stayready.change.domain.CandidateEvidence

data class PublishProposalsCommand(
    val basis: ProposalBasis,
    val evidence: CandidateEvidence,
)
