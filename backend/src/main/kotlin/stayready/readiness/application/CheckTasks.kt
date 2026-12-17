package stayready.readiness.application

fun interface CheckTasks {
    fun execute(task: Runnable)
}
