package stayready.readiness.application.command

fun interface CancellationEffect {
    fun cancel(check: CompletedCheck)
}
