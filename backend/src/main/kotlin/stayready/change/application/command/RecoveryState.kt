package stayready.change.application.command

import java.time.Instant

interface RecoveryState {
    fun current(
        property: String,
        reservation: String,
        at: Instant,
    ): RecoveryPlan?
}
