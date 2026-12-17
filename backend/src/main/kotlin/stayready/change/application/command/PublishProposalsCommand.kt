package stayready.change.application.command

import stayready.change.domain.CandidateEvidence
import stayready.shared.cqrs.application.Command

data class PublishProposalsCommand(
    val basis: ProposalBasis,
    val evidence: CandidateEvidence,
) : Command<Boolean>
