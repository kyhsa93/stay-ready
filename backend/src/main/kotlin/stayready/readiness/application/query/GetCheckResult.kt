package stayready.readiness.application.query

import com.fasterxml.jackson.annotation.JsonInclude
import stayready.readiness.application.support.ConditionView
import java.time.Instant

@JsonInclude(JsonInclude.Include.NON_NULL)
data class GetCheckResult(
    val id: String,
    val status: String,
    val requestedAt: Instant,
    val checkedAt: Instant? = null,
    val readiness: String? = null,
    val conditions: Map<String, ConditionView>? = null,
    val reasonCode: String? = null,
    val supersededByCheckId: String? = null,
)
