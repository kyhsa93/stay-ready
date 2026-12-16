package stayready.readiness.application.event

import stayready.platform.application.bus.Event
import stayready.readiness.application.command.CheckWork
import stayready.readiness.application.support.ResponseAdvice
import stayready.readiness.domain.Assessment
import stayready.readiness.domain.ReadinessEvidence
import java.time.Instant

data class CheckCompletedEvent(
    val work: CheckWork,
    val at: Instant,
    val evidence: ReadinessEvidence,
    val assessment: Assessment,
    val advice: ResponseAdvice,
) : Event {
    val cancelled get() = assessment.conditions.getValue("reservation").reasonCode == "cancelled"
}
