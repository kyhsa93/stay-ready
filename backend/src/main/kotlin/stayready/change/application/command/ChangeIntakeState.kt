package stayready.change.application.command

import java.time.Instant

interface ChangeIntakeState {
    fun current(
        request: CreateRoomChangeCommand,
        at: Instant,
    ): Boolean

    fun preApprovalRevocations(at: Instant): List<FaultRevocation>
}
