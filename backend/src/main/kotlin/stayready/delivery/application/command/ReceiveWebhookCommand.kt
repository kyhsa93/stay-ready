package stayready.delivery.application.command

import stayready.delivery.application.Envelope

data class ReceiveWebhookCommand(
    val event: Envelope,
)
