package stayready

import org.junit.jupiter.api.Test
import stayready.readiness.application.query.CurrentAssessment
import stayready.readiness.application.query.StoredObservation
import stayready.readiness.domain.Observation
import stayready.readiness.domain.ReadinessPolicyFixture
import kotlin.test.assertEquals

class ReadinessExpiryTests : ReadinessPolicyFixture() {
    @Test
    fun storedObservationAndNewCheckAgreeAtExpiry() {
        for (age in listOf(119L, 120L, 121L)) {
            val observedAt = now.minusSeconds(age)
            val evidence = normal.copy(grants = Observation(listOf(grant), observedAt))
            val checked = assess(evidence)
            val stored =
                assess(normal).conditions.mapValues { (kind, value) ->
                    val at = if (kind == "access") observedAt else now
                    StoredObservation(value.status, value.reasonCode, at, at)
                }
            val current = CurrentAssessment.from(stored, true, true, reservation.checkInAt, now, null)
            assertEquals(if (age < 120) "ready" else "not-ready", current.readiness)
            assertEquals(checked.readiness, current.readiness)
            val access = checked.conditions.getValue("access")
            assertEquals(access.status, current.conditions.getValue("access").status)
            assertEquals(access.reasonCode, current.conditions.getValue("access").reasonCode)
        }
    }
}
