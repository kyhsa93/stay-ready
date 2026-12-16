package stayready.readiness.application.command

fun interface BatchControl {
    fun fail(command: ExecuteBatchCommand): Boolean
}
