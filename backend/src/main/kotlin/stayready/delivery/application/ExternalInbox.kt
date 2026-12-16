package stayready.delivery.application

import java.time.Instant
import java.time.LocalDate

interface ExternalInbox {
    fun consume(
        subscriber: Subscriber,
        event: Envelope,
        now: Instant,
        apply: (LocalDate) -> Unit,
    ): Boolean
}
