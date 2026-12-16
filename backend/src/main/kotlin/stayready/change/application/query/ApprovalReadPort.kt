package stayready.change.application.query

fun interface ApprovalReadPort {
    fun find(
        property: String,
        changeId: String,
        proposalId: String,
    ): GetApprovalResult?
}
