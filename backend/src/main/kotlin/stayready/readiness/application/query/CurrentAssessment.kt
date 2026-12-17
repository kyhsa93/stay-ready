package stayready.readiness.application.query

import stayready.readiness.application.support.ConditionView
import stayready.readiness.application.support.ResponseAssessment
import stayready.readiness.application.support.ResponsePolicy
import java.time.Instant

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
                            ConditionView("unmet", "unassigned", fact?.lastConfirmedAt)
                        }

                        fact == null -> {
                            ConditionView("unknown", "source-unavailable", null)
                        }

                        fact.observedAt > now -> {
                            ConditionView("unknown", "invalid-observation-time", fact.lastConfirmedAt)
                        }

                        fact.status != "unknown" && fact.observedAt <= now.minusSeconds(120) -> {
                            ConditionView(
                                "unknown",
                                "expired",
                                fact.lastConfirmedAt,
                            )
                        }

                        else -> {
                            ConditionView(fact.status, fact.reasonCode, fact.lastConfirmedAt)
                        }
                    }
                }
            val verdict = if (ready && conditions.values.all { it.status == "met" }) "ready" else "not-ready"
            val advice =
                ResponsePolicy.recommend(
                    ResponseAssessment(verdict, conditions),
                    checkInAt,
                    now,
                    blockedReason,
                    assigneeMissing = observations["housekeeping"]?.assigneeMissing == true,
                )
            return CurrentAssessment(
                verdict,
                advice.priority,
                conditions,
                advice.reasonCodes,
                advice.recommendedAction,
            )
        }
    }
}
