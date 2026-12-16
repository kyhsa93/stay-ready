package stayready.readiness.application.command

import stayready.platform.application.bus.Command
import java.time.Instant

data class StartCheckCommand(
    val property: String,
    val reservation: String,
    val trigger: String,
    val key: String? = null,
    val noticeId: String? = null,
    val assignmentVersion: Long? = null,
    val requestedAt: Instant? = null,
    val batchId: String? = null,
) : Command<StartCheckResult>
