package stayready.readiness.domain

import java.time.Instant

data class CurrentAssessment(
    val readiness: String,
    val priority: String,
    val conditions: Map<String, Condition>,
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
            val advice =
                ResponsePolicy.recommend(
                    Assessment(verdict, conditions),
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
