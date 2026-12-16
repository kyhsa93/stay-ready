package stayready.readiness.application.query

import stayready.readiness.application.command.ExternalFact
import java.time.LocalDate

fun interface ImpactedArrivalQuery {
    fun lockTargets(
        fact: ExternalFact,
        day: LocalDate,
    ): List<String>
}
