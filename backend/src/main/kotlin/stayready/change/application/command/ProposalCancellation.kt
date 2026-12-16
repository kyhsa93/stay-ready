package stayready.change.application.command

fun interface ProposalCancellation {
    fun invalidatePending(changeId: String)
}
