package stayready.readiness.domain

internal data class CheckBasis(
    val generation: Long,
    val version: Long,
    val assignment: Long?,
    val cancelled: Boolean,
) {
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
