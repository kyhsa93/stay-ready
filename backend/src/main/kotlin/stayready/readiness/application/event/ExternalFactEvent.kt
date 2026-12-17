package stayready.readiness.application.event

import stayready.delivery.application.Envelope
import stayready.readiness.application.command.RefreshSourceResult
import stayready.shared.cqrs.application.Event

data class ExternalFactEvent(
    val event: Envelope,
    val sourceId: String,
    val reservationId: String?,
    val refresh: RefreshSourceResult,
) : Event
