package stayready.reporting.application

fun interface WorkflowTasks {
    fun execute(task: Runnable)
}
