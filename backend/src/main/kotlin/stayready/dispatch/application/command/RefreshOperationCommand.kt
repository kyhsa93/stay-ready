package stayready.dispatch.application.command

import stayready.dispatch.application.Command
import stayready.dispatch.application.request
import java.time.Instant

data class RefreshOperationCommand(
    val key: String,
    val request: Command,
    val now: Instant,
)
