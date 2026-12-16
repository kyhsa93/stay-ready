package stayready.readiness.application.command

import stayready.readiness.application.event.ExternalFactEvent
import java.time.LocalDate

fun interface ImpactedArrivalLock {
    fun lockTargets(
        fact: ExternalFactEvent,
        day: LocalDate,
    ): List<String>
}
