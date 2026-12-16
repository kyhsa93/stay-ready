package stayready.change.application.query

import java.time.Instant

data class ChangeRequest(
    val property: String,
    val reservation: String,
    val version: Long,
    val problemId: String,
    val room: String?,
    val reason: String,
)

data class FaultRevocation(
    val property: String,
    val reservation: String,
    val changeId: String,
    val room: String,
    val assignmentVersion: Long,
    val generation: Long,
)

interface ChangeIntakeQuery {
    fun current(
        request: ChangeRequest,
        at: Instant,
    ): Boolean

    fun preApprovalRevocations(at: Instant): List<FaultRevocation>
}
