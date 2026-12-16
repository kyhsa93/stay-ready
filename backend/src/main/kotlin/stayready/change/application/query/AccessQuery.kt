package stayready.change.application.query

interface AccessQuery {
    fun find(changeId: String): AccessPreparation?

    fun prepared(): List<PreparedAccess>
}
