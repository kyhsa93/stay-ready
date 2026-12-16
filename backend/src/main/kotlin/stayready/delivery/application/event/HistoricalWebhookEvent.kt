package stayready.delivery.application.event

import stayready.delivery.application.Envelope
import stayready.platform.application.bus.Event

data class HistoricalWebhookEvent(
    val envelope: Envelope,
) : Event
