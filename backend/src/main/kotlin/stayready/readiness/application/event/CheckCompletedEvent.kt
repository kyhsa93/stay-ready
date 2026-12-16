package stayready.readiness.application.event

import stayready.readiness.application.command.CheckWork
import stayready.readiness.domain.Assessment
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ResponseAdvice
import java.time.Instant

data class CheckCompletedEvent(
    val work: CheckWork,
    val at: Instant,
    val evidence: ReadinessEvidence,
    val assessment: Assessment,
    val advice: ResponseAdvice,
)
