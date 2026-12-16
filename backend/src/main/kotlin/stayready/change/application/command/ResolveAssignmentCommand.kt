package stayready.change.application.command

import stayready.change.domain.AssignmentResult
import java.time.Instant

data class ResolveAssignmentCommand(
    val property: String,
    val reservation: String,
    val changeId: String,
    val proposalId: String,
    val result: AssignmentResult,
    val operationKey: String,
    val reason: String?,
    val at: Instant,
)
