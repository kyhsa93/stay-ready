package stayready.readiness.application.command

data class StartCheckCommand(
    val property: String,
    val reservation: String,
    val trigger: String,
    val key: String? = null,
    val noticeId: String? = null,
    val assignmentVersion: Long? = null,
)
