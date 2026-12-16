package stayready.dispatch.application.command

import java.time.Instant

data class RetryOperationCommand(
    val key: String,
    val now: Instant,
)
