package stayready.readiness.application.command

data class ExecuteBatchCommand(
    val propertyId: String,
    val checkId: String,
)
