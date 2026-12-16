package stayready.readiness.application.command

import stayready.delivery.application.Envelope

data class ExternalFact(
    val event: Envelope,
    val sourceId: String,
    val reservationId: String?,
    val refresh: RefreshSourceResult,
)
