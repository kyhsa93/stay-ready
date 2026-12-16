package stayready.change.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

data class StayRequest(
    val propertyId: String,
    val requiredRoomGrade: String,
    val checkIn: LocalDate,
    val checkOut: LocalDate,
    val currentRoomId: String?,
) {
    init {
        require(propertyId.isNotBlank() && requiredRoomGrade.isNotBlank() && checkOut > checkIn)
    }
}

data class AvailableRoom(
    val propertyId: String,
    val roomId: String,
    val grade: String,
    val availableFrom: LocalDate,
    val availableUntil: LocalDate,
)

data class Availability(
    val request: StayRequest,
    val observedAt: Instant,
    val rooms: List<AvailableRoom>,
    val complete: Boolean,
)

data class RoomInspection(
    val propertyId: String,
    val roomId: String,
    val observedAt: Instant,
    val cleaned: Boolean,
    val inspected: Boolean,
    val outOfService: Boolean,
)

enum class Eligibility { ELIGIBLE, INELIGIBLE, UNKNOWN }

data class CandidateSelection(
    val roomIds: List<String>,
    val blockedReason: String?,
)

class CandidatePolicy(
    private val lifetime: Duration = Duration.ofSeconds(120),
) {
    init {
        require(!lifetime.isZero && !lifetime.isNegative)
    }

    private fun fresh(
        at: Instant,
        now: Instant,
    ) = at <= now && Duration.between(at, now) < lifetime

    private fun usable(
        request: StayRequest,
        source: Availability?,
        now: Instant,
    ) = source != null && source.complete && source.request == request && fresh(source.observedAt, now)

    fun eligibility(
        request: StayRequest,
        roomId: String,
        source: Availability?,
        inspection: RoomInspection?,
        now: Instant,
    ): Eligibility {
        if (roomId == request.currentRoomId || roomId.isBlank()) return Eligibility.INELIGIBLE
        if (!usable(request, source, now)) return Eligibility.UNKNOWN
        if (requireNotNull(source).rooms.none { it.roomId == roomId && it.covers(request) }) return Eligibility.INELIGIBLE
        return inspect(request, roomId, inspection, now)
    }

    private fun AvailableRoom.covers(request: StayRequest) =
        roomId.isNotBlank() && roomId != request.currentRoomId && propertyId == request.propertyId &&
            grade == request.requiredRoomGrade && availableFrom <= request.checkIn && availableUntil >= request.checkOut

    private fun inspect(
        request: StayRequest,
        roomId: String,
        inspection: RoomInspection?,
        now: Instant,
    ): Eligibility {
        if (inspection == null || inspection.propertyId != request.propertyId || inspection.roomId != roomId ||
            !fresh(inspection.observedAt, now)
        ) {
            return Eligibility.UNKNOWN
        }
        return if (inspection.cleaned && inspection.inspected && !inspection.outOfService) Eligibility.ELIGIBLE else Eligibility.INELIGIBLE
    }

    fun candidates(
        request: StayRequest,
        source: Availability?,
        now: Instant,
    ): List<String> {
        if (!usable(request, source, now)) return emptyList()
        return requireNotNull(source)
            .rooms
            .filter { it.covers(request) }
            .map { it.roomId }
            .distinct()
    }

    fun select(
        request: StayRequest,
        source: Availability?,
        inspections: Map<String, RoomInspection>,
        now: Instant,
    ): CandidateSelection {
        if (!usable(request, source, now)) return CandidateSelection(emptyList(), "candidate-source-unknown")
        val results =
            candidates(request, source, now).associateWith {
                inspect(request, it, inspections[it], now)
            }
        val eligible = results.filterValues { it == Eligibility.ELIGIBLE }.keys.sorted()
        val reason =
            when {
                eligible.isNotEmpty() -> null
                Eligibility.UNKNOWN in results.values -> "candidate-source-unknown"
                else -> "no-eligible-room"
            }
        return CandidateSelection(eligible, reason)
    }
}
