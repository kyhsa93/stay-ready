package stayready.readiness.application.command

interface AssignmentProblemStore {
    fun needsDelivery(
        id: String,
        version: Long,
    ): Boolean
}
