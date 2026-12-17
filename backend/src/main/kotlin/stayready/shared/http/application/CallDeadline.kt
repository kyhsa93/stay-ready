package stayready.shared.http.application

import java.time.Duration

class CallDeadline(
    duration: Duration,
) {
    private val end = System.nanoTime() + duration.toNanos()

    fun remaining(): Long = (end - System.nanoTime()).coerceAtLeast(0)

    fun <T> within(block: () -> T): T {
        val previous = current.get()
        current.set(this)
        return try {
            block()
        } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
    }

    companion object {
        private val current = ThreadLocal<CallDeadline>()

        fun limit(nanos: Long): Long = current.get()?.remaining()?.coerceAtMost(nanos) ?: nanos
    }
}
