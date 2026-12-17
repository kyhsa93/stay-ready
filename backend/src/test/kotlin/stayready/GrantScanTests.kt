package stayready

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import stayready.change.application.command.ChangeIntakeState
import stayready.change.application.command.RevocationState
import stayready.change.application.support.GrantReviewSources
import stayready.change.application.worker.GrantReviewWorker
import stayready.change.domain.GrantReview
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.integration.application.GrantSource
import java.time.Clock

class GrantScanTests {
    @Test
    fun oneTickDoesNotCallAllBlockedReservations() {
        val candidates =
            (1..1000).map {
                GrantReview("p1", "r$it", "c${it.toString().padStart(4, '0')}", "room", 1, true, 1)
            }
        val assignments = Mockito.mock(RevocationState::class.java)
        var cursor: String? = null
        for (page in candidates.chunked(16)) {
            Mockito.`when`(assignments.confirmedAssignments(cursor)).thenReturn(page)
            cursor = page.last().changeId
        }
        val grants = Mockito.mock(GrantSource::class.java)
        val reviews =
            GrantReviewSources(
                Mockito.mock(ChangeIntakeState::class.java),
                assignments,
                grants,
                Clock.systemUTC(),
            )
        val worker =
            GrantReviewWorker(
                reviews,
                Mockito.mock(CommandBus::class.java),
                Mockito.mock(ArrivalLock::class.java),
            )
        worker.runNext()
        val calls = Mockito.mockingDetails(grants).invocations.size
        assertTrue(calls == 16, "모의 출입 조회 $calls / ${candidates.size}")
        repeat(62) { worker.runNext() }
        Mockito.verify(grants).grants("p1", "r1000")
        assertTrue(Mockito.mockingDetails(grants).invocations.size == 1000)
        val last = candidates.last()
        Mockito.`when`(assignments.confirmedAssignments(changeId = last.changeId)).thenReturn(listOf(last))
        assertTrue(reviews.find(last.changeId) == last)
    }
}
