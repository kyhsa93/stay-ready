package stayready.readiness.application.query

import stayready.readiness.domain.Assessment
import stayready.readiness.domain.Condition
import stayready.readiness.domain.ResponsePolicy
import java.time.Instant

data class StoredObservation(
    val status: String,
    val reasonCode: String?,
    val observedAt: Instant,
    val lastConfirmedAt: Instant?,
)

data class ConditionView(
    val status: String,
    val reasonCode: String?,
    val lastConfirmedAt: Instant?,
)

data class CurrentAssessment(
    val readiness: String,
    val priority: String,
    val conditions: Map<String, ConditionView>,
    val reasonCodes: List<String>,
    val recommendedAction: String?,
) {
    companion object {
        fun from(
            observations: Map<String, StoredObservation>,
            ready: Boolean,
            assigned: Boolean,
            checkInAt: Instant,
            now: Instant,
            blockedReason: String?,
        ): CurrentAssessment {
            val conditions =
                listOf("reservation", "assignment", "housekeeping", "access", "notice").associateWith { kind ->
                    val fact = observations[kind]
                    when {
                        kind == "assignment" && !assigned -> {
                            Condition("unmet", "unassigned", fact?.lastConfirmedAt)
                        }

                        fact == null -> {
                            Condition("unknown", "source-unavailable", null)
                        }

                        fact.observedAt > now -> {
                            Condition("unknown", "invalid-observation-time", fact.lastConfirmedAt)
                        }

                        fact.status != "unknown" && fact.observedAt <= now.minusSeconds(120) -> {
                            Condition(
                                "unknown",
                                "expired",
                                fact.lastConfirmedAt,
                            )
                        }

                        else -> {
                            Condition(fact.status, fact.reasonCode, fact.lastConfirmedAt)
                        }
                    }
                }
            val verdict = if (ready && conditions.values.all { it.status == "met" }) "ready" else "not-ready"
            val advice = ResponsePolicy.recommend(Assessment(verdict, conditions), checkInAt, now, blockedReason)
            return CurrentAssessment(
                verdict,
                advice.priority,
                conditions.mapValues { (_, v) -> ConditionView(v.status, v.reasonCode, v.lastConfirmedAt) },
                advice.reasonCodes,
                advice.recommendedAction,
            )
        }
    }
}
