package stayready.readiness.application.query

import com.fasterxml.jackson.annotation.JsonInclude
import java.time.Instant

@JsonInclude(JsonInclude.Include.NON_NULL)
data class GetBatchResult(
    val id: String,
    val status: String,
    val updatedAt: Instant,
    val reasonCode: String? = if (status == "failed") "batch-execution-failed" else null,
)
