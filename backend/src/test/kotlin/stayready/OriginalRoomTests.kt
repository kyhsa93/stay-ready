package stayready

import org.junit.jupiter.api.Test
import stayready.dispatch.domain.OperationBasis
import stayready.dispatch.domain.OperationRequest
import stayready.dispatch.domain.recoveryTarget
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.domain.Observation
import stayready.readiness.domain.ReadinessPolicy
import stayready.readiness.domain.ReadinessPolicyFixture
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OriginalRoomTests : ReadinessPolicyFixture() {
    @Test
    fun revocationInProgressIsNotReady() {
        val pending = ReadinessPolicy().assess(normal, now, zone, revoking = true)
        assertEquals("not-ready", pending.readiness)
        assertEquals("previous-grant-not-revoked", pending.conditions.getValue("access").reasonCode)
        assertEquals("ready", assess(normal).readiness)
    }

    @Test
    fun sameAssignmentAndCurrentReservationAreRequired() {
        for (age in listOf(-1L, 0L, 119L, 120L)) {
            val booking = GetReservationResult.Found(Observation(reservation, now.minusSeconds(age)))
            assertEquals(age in 0..119, booking.matches("A", 12, 7, "1203", start, period.endsOn, zone, now))
            assertFalse(booking.matches("A", 13, 7, "1203", start, period.endsOn, zone, now))
            assertFalse(booking.matches("A", 12, 8, "1203", start, period.endsOn, zone, now))
        }
    }

    @Test
    fun recoveryKeyDoesNotAuthoriseAnotherRoomOrGeneration() {
        val arrival = OperationBasis(12, 7, "1203", 3, false)
        val target = recoveryTarget("1203", "case1")
        val request = OperationRequest("p", "A", "access-grant", 7, target, "{}", "case1", 3)
        assertTrue(request.allowedBy(arrival))
        assertFalse(request.allowedBy(arrival.copy(room = "1204")))
        assertFalse(request.allowedBy(arrival.copy(generation = 4)))
        assertFalse(request.allowedBy(arrival.copy(cancelled = true)))
        assertNotEquals(target, recoveryTarget("1203", "case2"))
    }
}
