package stayready.dispatch.domain

import java.time.Instant

internal object RecoveryPolicy {
    fun due(
        status: String,
        number: Long,
        reason: String?,
        scheduled: Instant,
        updated: Instant,
        now: Instant,
    ): Boolean {
        val wait =
            when (status) {
                "scheduled" -> {
                    return scheduled <= now
                }

                "in-flight" -> {
                    if (reason == "pending") 60L else 5L
                }

                "unknown" -> {
                    if (reason == null || reason == "response-lost") 5L else 60L
                }

                "transient-failure" -> {
                    when (number) {
                        0L -> 10L
                        1L -> 30L
                        2L -> 60L
                        else -> return false
                    }
                }

                else -> {
                    return false
                }
            }
        return now >= updated.plusSeconds(wait)
    }
}
