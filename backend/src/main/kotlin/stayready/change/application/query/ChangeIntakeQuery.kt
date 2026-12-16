package stayready.change.application.query

import java.time.Instant

interface ChangeIntakeQuery {
    fun current(
        request: RoomChangeBasis,
        at: Instant,
    ): Boolean

    fun preApprovalRevocations(at: Instant): List<FaultRevocation>
}
