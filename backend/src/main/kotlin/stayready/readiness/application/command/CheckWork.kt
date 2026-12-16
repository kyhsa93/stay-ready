package stayready.readiness.application.command

import java.time.Instant
import java.time.ZoneId

data class CheckWork(
    val ticket: CheckTicket,
    val trigger: String,
    val noticeId: String?,
    val zone: ZoneId,
    val checkInAt: Instant,
    val current: Boolean,
)
