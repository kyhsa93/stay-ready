package stayready.readiness.application.event

import stayready.delivery.application.Envelope
import stayready.platform.application.bus.Event
import stayready.readiness.application.command.RefreshSourceResult

data class ExternalFactEvent(
    val event: Envelope,
    val sourceId: String,
    val reservationId: String?,
    val refresh: RefreshSourceResult,
) : Event
