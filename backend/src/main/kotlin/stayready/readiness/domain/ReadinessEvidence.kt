package stayready.readiness.domain

import java.time.Instant
import java.time.LocalDate

data class Observation<T>(
    val value: T,
    val observedAt: Instant,
    val sourceVersion: Long? = null,
)

data class RoomPeriod(
    val roomId: String,
    val startsOn: LocalDate,
    val endsOn: LocalDate,
)

data class Reservation(
    val id: String,
    val status: String,
    val reservationVersion: Long,
    val checkInAt: Instant,
    val checkOutDate: LocalDate,
    val requiredRoomGrade: String,
    val assignmentVersion: Long?,
    val assignments: List<RoomPeriod>,
    val overlaps: List<RoomPeriod>,
)

data class RoomCondition(
    val roomId: String,
    val cleaned: Boolean,
    val inspected: Boolean,
    val outOfService: Boolean,
    val assigneeId: String?,
)

data class AccessGrant(
    val grantId: String,
    val roomId: String,
    val assignmentVersion: Long,
    val status: String,
)

data class GuestNotice(
    val operationKey: String,
    val roomId: String,
    val assignmentVersion: Long,
    val status: String,
    val noticeId: String?,
    val dispatchedAt: Instant?,
    val retryable: Boolean? = null,
)

data class ReadinessEvidence(
    val reservation: Observation<Reservation>?,
    val housekeeping: Observation<RoomCondition>?,
    val grants: Observation<List<AccessGrant>>?,
    val notices: Observation<List<GuestNotice>>?,
    val lastConfirmed: Map<String, Instant> = emptyMap(),
)
