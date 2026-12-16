package stayready.readiness.application.command

import java.time.Instant

data class CheckTicket(
    val id: String,
    val property: String,
    val reservation: String,
    val generation: Long,
    val reservationVersion: Long,
    val assignmentVersion: Long?,
)

data class CheckRequest(
    val property: String,
    val reservation: String,
    val trigger: String,
    val key: String? = null,
    val noticeId: String? = null,
    val assignmentVersion: Long? = null,
)

sealed interface CheckAcceptance {
    data class Started(
        val ticket: CheckTicket,
    ) : CheckAcceptance

    data class Replay(
        val id: String,
    ) : CheckAcceptance

    data object Ineligible : CheckAcceptance
}

sealed interface CheckResult {
    data class Verdict(
        val readiness: String,
        val priority: String,
        val reason: String? = null,
    ) : CheckResult {
        init {
            require(readiness in setOf("ready", "not-ready", "excluded"))
            require(priority in setOf("normal", "watch", "urgent"))
        }
    }

    data class Failed(
        val code: String,
    ) : CheckResult
}

interface CheckStore {
    fun start(
        request: CheckRequest,
        at: Instant,
    ): CheckAcceptance

    fun finish(
        ticket: CheckTicket,
        at: Instant,
        result: CheckResult,
        saveObservationsAndEffects: () -> Unit,
    ): Boolean
}
