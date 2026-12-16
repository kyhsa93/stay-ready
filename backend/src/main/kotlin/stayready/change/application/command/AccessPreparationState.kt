package stayready.change.application.command

interface AccessPreparationState {
    fun find(changeId: String): AccessPreparation?

    fun prepared(): List<PreparedAccess>
}
