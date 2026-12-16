package stayready.delivery.application.command

import stayready.delivery.application.Envelope
import java.time.Instant

data class ReceiveWebhookCommand(
    val event: Envelope,
    val receivedAt: Instant,
)
