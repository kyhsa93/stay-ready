package stayready.dispatch.application.command

data class ExecuteOperationCommand(
    val key: String? = null,
    val probe: Boolean = false,
)
