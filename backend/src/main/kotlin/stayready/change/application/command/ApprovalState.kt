package stayready.change.application.command

interface ApprovalState {
    fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ): ApprovalTarget?
}
