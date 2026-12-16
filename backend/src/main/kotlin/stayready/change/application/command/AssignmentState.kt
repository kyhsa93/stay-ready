package stayready.change.application.command

import stayready.change.domain.AssignmentBasis

interface AssignmentState {
    fun approved(
        property: String,
        reservation: String,
        changeId: String,
        proposalId: String,
    ): AssignmentBasis?
}
