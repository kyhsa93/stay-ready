package stayready.change.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantEvidence
import stayready.change.domain.GrantReview
import stayready.change.domain.PriorGrant
import stayready.platform.application.GrantSource
import stayready.platform.application.Snapshot
import java.time.Clock

interface RevocationQuery {
    fun confirmedAssignments(): List<GrantReview>

    fun existing(review: GrantReview): Set<Pair<Long, String>>
}

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GrantReviews(
    private val intake: ChangeIntakeQuery,
    private val query: RevocationQuery,
    private val source: GrantSource,
    private val clock: Clock,
) {
    fun pending(): List<GrantReview> {
        val faults =
            intake.preApprovalRevocations(clock.instant()).map {
                GrantReview(it.property, it.reservation, it.changeId, it.room, it.assignmentVersion, false, it.generation)
            }
        return faults + query.confirmedAssignments()
    }

    fun collect(review: GrantReview): GrantEvidence? {
        val snapshot = source.grants(review.property, review.reservation) as? Snapshot.Complete ?: return null
        return GrantEvidence(
            snapshot.observedAt,
            snapshot.items.map { PriorGrant(it.grantId, it.roomId, it.assignmentVersion, it.status == "active") },
        )
    }

    fun existing(review: GrantReview) = query.existing(review)
}
