package stayready.dispatch.domain

internal data class OperationTransition(
    val status: String,
    val reason: String?,
    val blockedStep: String?,
) {
    companion object {
        fun scheduled() = OperationTransition("scheduled", null, null)

        fun handoff(allowed: Boolean) =
            if (allowed) OperationTransition("in-flight", null, null) else OperationTransition("cancelled", "ineligible", null)

        fun outcome(
            kind: String,
            status: String,
            reason: String?,
            eligible: Boolean,
        ): OperationTransition {
            val blocked =
                if (!eligible || status !in setOf("unknown", "transient-failure", "permanent-failure")) {
                    null
                } else {
                    when (kind) {
                        "assignment-change", "access-revocation" -> "access-grant"
                        "access-grant" -> "guest-notice"
                        "guest-notice" -> "recheck"
                        else -> null
                    }
                }
            return OperationTransition(status, reason, blocked)
        }
    }
}
