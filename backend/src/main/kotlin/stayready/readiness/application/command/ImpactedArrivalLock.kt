package stayready.readiness.application.command

import java.time.LocalDate

fun interface ImpactedArrivalLock {
    fun lockTargets(
        fact: ExternalFact,
        day: LocalDate,
    ): List<String>
}
