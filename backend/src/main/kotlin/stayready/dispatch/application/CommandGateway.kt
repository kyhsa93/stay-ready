package stayready.dispatch.application

import java.time.Instant

interface CommandGateway {
    fun submit(attempt: Attempt): CommandReply

    fun lookup(attempt: Attempt): CommandReply
}

sealed interface CommandReply {
    data class NotSent(
        val reason: String,
    ) : CommandReply

    data object NotReceived : CommandReply

    data object Unknown : CommandReply

    data object Conflict : CommandReply

    data class Rejected(
        val httpStatus: Int,
    ) : CommandReply

    data class Confirmed(
        val lastAttemptNo: Long,
        val updatedAt: Instant,
        val result: CommandResult,
    ) : CommandReply
}

sealed interface CommandResult {
    data object Pending : CommandResult

    data class Succeeded(
        val resultJson: String,
    ) : CommandResult

    data class Failed(
        val reasonCode: String,
        val retryable: Boolean,
    ) : CommandResult
}
