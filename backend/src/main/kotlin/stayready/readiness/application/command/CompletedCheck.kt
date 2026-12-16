package stayready.readiness.application.command

import stayready.readiness.domain.Assessment
import stayready.readiness.domain.ReadinessEvidence
import stayready.readiness.domain.ResponseAdvice
import java.time.Instant

data class CompletedCheck(
    val work: CheckWork,
    val at: Instant,
    val evidence: ReadinessEvidence,
    val assessment: Assessment,
    val advice: ResponseAdvice,
)
