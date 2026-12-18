package stayready.readiness.application.event

import stayready.readiness.application.command.CheckWork
import stayready.readiness.application.support.ResponseAdvice
import stayready.readiness.domain.Assessment
import stayready.readiness.domain.ReadinessEvidence
import stayready.shared.cqrs.application.Event
import java.time.Instant

data class CheckCompletedEvent(
    val work: CheckWork,
    val at: Instant,
    val evidence: ReadinessEvidence,
    val assessment: Assessment,
    val advice: ResponseAdvice,
) : Event {
    val assigned get() = assessment.conditions.getValue("assignment").status == "met"
    val missingAccess get() =
        assessment.conditions.getValue("access").reasonCode == "grant-missing" &&
            evidence.grants?.value?.all { it.status == "revoked" } == true
    val revoked get() =
        evidence.grants
            ?.value
            .orEmpty()
            .filter { it.status == "revoked" }
            .map { it.grantId }
    val cancelled get() = assessment.conditions.getValue("reservation").reasonCode == "cancelled"
}
