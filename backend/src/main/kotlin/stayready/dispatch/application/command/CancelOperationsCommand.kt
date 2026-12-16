package stayready.dispatch.application.command

import java.time.Instant

data class CancelOperationsCommand(
    val property: String,
    val reservation: String,
    val now: Instant,
)
