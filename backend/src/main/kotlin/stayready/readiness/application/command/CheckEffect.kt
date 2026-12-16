package stayready.readiness.application.command

fun interface CheckEffect {
    fun apply(check: CompletedCheck)
}
