package stayready.readiness.application.command

fun interface CheckControl {
    fun beforeCommit(work: CheckWork): String?
}
