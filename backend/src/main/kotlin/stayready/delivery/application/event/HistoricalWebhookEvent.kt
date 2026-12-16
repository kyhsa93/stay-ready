package stayready.delivery.application.event

import stayready.delivery.application.Envelope

data class HistoricalWebhookEvent(
    val envelope: Envelope,
)
