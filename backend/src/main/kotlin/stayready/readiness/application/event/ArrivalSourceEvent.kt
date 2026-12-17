package stayready.readiness.application.event

import stayready.shared.cqrs.application.Event
import java.time.LocalDate

data class ArrivalSourceEvent(
    val fact: ExternalFactEvent,
    val day: LocalDate,
) : Event
