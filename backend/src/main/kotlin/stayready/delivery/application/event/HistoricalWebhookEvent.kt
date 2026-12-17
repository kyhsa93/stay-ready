package stayready.delivery.application.event

import stayready.delivery.application.Envelope
import stayready.shared.cqrs.application.Event

data class HistoricalWebhookEvent(
    val envelope: Envelope,
) : Event
