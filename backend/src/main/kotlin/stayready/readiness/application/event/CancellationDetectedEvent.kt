package stayready.readiness.application.event

import stayready.shared.cqrs.application.Event

data class CancellationDetectedEvent(
    val property: String,
    val reservation: String,
    val version: Long,
) : Event
