package stayready.readiness.application.command

fun interface GrantRevocationState {
    fun revoking(
        ticket: CheckTicket,
        grant: String,
    ): Boolean
}
