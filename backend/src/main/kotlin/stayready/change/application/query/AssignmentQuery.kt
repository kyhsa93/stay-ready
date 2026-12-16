package stayready.change.application.query

import stayready.change.domain.AssignmentBasis

interface AssignmentQuery {
    fun approved(
        property: String,
        reservation: String,
        changeId: String,
        proposalId: String,
    ): AssignmentBasis?
}
