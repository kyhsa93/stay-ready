package stayready.readiness.application.event

import stayready.platform.application.bus.Event
import java.time.LocalDate

data class ArrivalSourceEvent(
    val fact: ExternalFactEvent,
    val day: LocalDate,
) : Event
