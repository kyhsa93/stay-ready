package stayready.readiness.domain

import java.time.Instant
import java.util.UUID

data class OpenProblem(
    val id: String,
    val target: String,
    val reason: String,
    val openedAt: Instant,
)

internal class ProblemChanges(
    private val existing: List<OpenProblem>,
) {
    val closed = mutableMapOf<String, Instant>()
    var opened: OpenProblem? = null
        private set

    fun close(
        at: Instant,
        matches: (OpenProblem) -> Boolean,
    ) {
        existing.filter(matches).forEach { closed[it.id] = at }
    }

    fun open(
        target: String,
        reason: String,
        at: Instant,
    ): OpenProblem {
        val previous = existing.singleOrNull { it.target == target && it.reason == reason }
        if (previous != null) return previous
        return OpenProblem(UUID.randomUUID().toString().replace("-", ""), target, reason, at).also { opened = it }
    }
}
