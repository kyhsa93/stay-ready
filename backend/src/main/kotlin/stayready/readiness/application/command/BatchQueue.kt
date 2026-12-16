package stayready.readiness.application.command

interface BatchQueue {
    fun zones(): Map<String, String>

    fun pending(): List<ExecuteBatchCommand>

    fun checkStatus(id: String): String?
}
