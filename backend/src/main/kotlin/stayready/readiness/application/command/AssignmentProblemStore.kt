package stayready.readiness.application.command

import java.time.Instant

interface AssignmentProblemStore {
    fun existing(problem: AssignmentProblem): String?

    fun open(
        problem: AssignmentProblem,
        id: String,
        at: Instant,
    )

    fun resolve(
        ticket: CheckTicket,
        at: Instant,
    )

    fun needsDelivery(
        id: String,
        version: Long,
    ): Boolean
}
