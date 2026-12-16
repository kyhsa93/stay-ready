package stayready.readiness.application.event

import stayready.platform.application.bus.Event

data class CancellationDetectedEvent(
    val property: String,
    val reservation: String,
    val version: Long,
) : Event
