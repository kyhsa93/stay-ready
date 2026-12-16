package stayready.delivery.application.command

import stayready.delivery.application.Envelope
import stayready.delivery.domain.Receipt
import stayready.platform.application.bus.Command
import java.time.Instant

data class ReceiveWebhookCommand(
    val event: Envelope,
    val receivedAt: Instant,
) : Command<Receipt>
