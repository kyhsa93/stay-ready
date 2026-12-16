package stayready.readiness.application.command

sealed interface ExecuteCheckResult {
    data class Verdict(
        val readiness: String,
        val priority: String,
        val reason: String? = null,
    ) : ExecuteCheckResult {
        init {
            require(readiness in setOf("ready", "not-ready", "excluded"))
            require(priority in setOf("normal", "watch", "urgent"))
        }
    }

    data class Failed(
        val code: String,
    ) : ExecuteCheckResult
}
