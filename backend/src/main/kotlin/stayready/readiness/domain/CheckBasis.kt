package stayready.readiness.domain

internal data class CheckBasis(
    val generation: Long,
    val version: Long,
    val assignment: Long?,
    val cancelled: Boolean,
) {
    data class Conclusion(
        val result: String,
        val reason: String?,
    )

    fun conclude(
        current: Boolean,
        verdict: String?,
        reason: String?,
    ): Conclusion =
        when {
            cancelled -> Conclusion("excluded", "cancelled")
            !current -> Conclusion("superseded", "newer-check")
            verdict == null -> Conclusion("failed", reason)
            else -> Conclusion(verdict, reason)
        }

    fun matches(
        expectedGeneration: Long,
        expectedVersion: Long,
        expectedAssignment: Long?,
    ): Boolean = generation == expectedGeneration && version == expectedVersion && assignment == expectedAssignment

    fun acceptsFinal(
        noticeId: String?,
        requestedAssignment: Long?,
    ): Boolean = !noticeId.isNullOrBlank() && requestedAssignment != null && requestedAssignment == assignment
}
