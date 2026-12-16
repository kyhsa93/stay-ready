package stayready.change.application.query

fun interface ApprovalQuery {
    fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ): GetApprovalResult?
}
