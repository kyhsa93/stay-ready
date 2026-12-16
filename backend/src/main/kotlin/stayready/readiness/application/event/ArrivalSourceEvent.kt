package stayready.readiness.application.event

import java.time.LocalDate

data class ArrivalSourceEvent(
    val fact: ExternalFactEvent,
    val day: LocalDate,
)
