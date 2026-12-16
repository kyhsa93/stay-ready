package stayready.change.application.query

interface ApprovalQuery {
    fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ): ApprovalTarget?
}
