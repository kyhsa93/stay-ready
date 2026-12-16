package stayready.dispatch.domain

internal data class OperationBasis(
    val reservationVersion: Long,
    val assignmentVersion: Long?,
    val room: String?,
    val generation: Long,
    val cancelled: Boolean,
) {
    fun permits(
        kind: String,
        version: Long,
        target: String,
        expectedGeneration: Long?,
    ): Boolean {
        if (cancelled || target.isBlank() || version < 0 || (expectedGeneration != null && generation != expectedGeneration)) return false
        return when (kind) {
            "assignment-change" -> version == reservationVersion
            "access-grant", "guest-notice" -> assignmentVersion == version && room == target
            "access-revocation" -> true
            "housekeeping-alert" -> assignmentVersion == version
            else -> false
        }
    }
}
