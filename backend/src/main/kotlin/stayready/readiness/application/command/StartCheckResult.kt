package stayready.readiness.application.command

sealed interface StartCheckResult {
    data class Started(
        val ticket: CheckTicket,
    ) : StartCheckResult

    data class Replay(
        val id: String,
    ) : StartCheckResult

    data object Ineligible : StartCheckResult
}
