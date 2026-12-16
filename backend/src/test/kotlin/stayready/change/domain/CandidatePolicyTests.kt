package stayready.change.domain

import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CandidatePolicyTests {
    private val now = Instant.parse("2026-12-16T06:30:00Z")
    private val start = LocalDate.of(2026, 12, 16)
    private val stay = StayRequest("p1", "standard", start, start.plusDays(2), "1203")
    private val room = AvailableRoom("p1", "1205", "standard", stay.checkIn, stay.checkOut)
    private val source = Availability(stay, now, listOf(room), true)
    private val clean = RoomInspection("p1", "1205", now, true, true, false)
    private val policy = CandidatePolicy()

    private fun select(
        available: Availability?,
        inspection: RoomInspection = clean,
    ) = policy.select(stay, available, mapOf("1205" to inspection), now)

    @Test
    fun samePropertyGradeAndEveryNight() {
        for (invalid in listOf(
            room.copy(propertyId = "p2"),
            room.copy(grade = "suite"),
            room.copy(roomId = "1203"),
            room.copy(availableUntil = start.plusDays(1)),
            room.copy(availableFrom = start.plusDays(1)),
        )) {
            assertEquals("no-eligible-room", select(source.copy(rooms = listOf(invalid))).blockedReason)
        }
        val unassigned = stay.copy(currentRoomId = null)
        val available = source.copy(request = unassigned)
        assertEquals(Eligibility.ELIGIBLE, policy.eligibility(unassigned, "1205", available, clean, now))
    }

    @Test
    fun recheckBeforeApproval() {
        assertEquals(listOf("1205"), select(source).roomIds)
        for (invalid in listOf(clean.copy(inspected = false), clean.copy(cleaned = false), clean.copy(outOfService = true))) {
            assertEquals(Eligibility.INELIGIBLE, policy.eligibility(stay, "1205", source, invalid, now))
            assertEquals("no-eligible-room", select(source, invalid).blockedReason)
        }
        val taken = source.copy(rooms = emptyList())
        assertEquals(Eligibility.INELIGIBLE, policy.eligibility(stay, "1205", taken, null, now))
        assertEquals("no-eligible-room", select(taken).blockedReason)
        assertEquals(Eligibility.UNKNOWN, policy.eligibility(stay, "1205", source, null, now))
    }

    @Test
    fun unknownEvidenceIsNotProofOfNoRooms() {
        val expired = now.minusSeconds(120)
        for (unavailable in listOf(
            null,
            source.copy(complete = false),
            source.copy(observedAt = expired),
            source.copy(request = stay.copy(propertyId = "p2")),
        )) {
            assertEquals(CandidateSelection(emptyList(), "candidate-source-unknown"), select(unavailable))
        }
        for (invalid in listOf(clean.copy(observedAt = expired), clean.copy(roomId = "1204"), clean.copy(propertyId = "p2"))) {
            assertEquals("candidate-source-unknown", select(source, invalid).blockedReason)
        }
        val recovered = select(source, clean.copy(observedAt = expired.plusSeconds(1)))
        assertEquals(listOf("1205"), recovered.roomIds)
        assertNull(recovered.blockedReason)
    }

    @Test
    fun partialInspectionsExposeOnlyConfirmedCandidates() {
        val multiple = source.copy(rooms = listOf(room, room.copy(roomId = "1206")))
        assertEquals(CandidateSelection(listOf("1205"), null), select(multiple))
        assertEquals("candidate-source-unknown", select(multiple, clean.copy(inspected = false)).blockedReason)
    }
}
