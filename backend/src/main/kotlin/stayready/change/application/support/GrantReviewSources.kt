package stayready.change.application.support

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.ChangeIntakeState
import stayready.change.application.command.RevocationState
import stayready.change.domain.GrantEvidence
import stayready.change.domain.GrantReview
import stayready.change.domain.PriorGrant
import stayready.shared.http.application.Snapshot
import stayready.shared.integration.application.GrantSource
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GrantReviewSources(
    private val intake: ChangeIntakeState,
    private val state: RevocationState,
    private val source: GrantSource,
    private val clock: Clock,
) {
    fun page(
        confirmed: Boolean,
        after: String?,
        changeId: String? = null,
    ): List<GrantReview> {
        if (confirmed) return state.confirmedAssignments(after, changeId)
        return intake.preApprovalRevocations(clock.instant(), after, changeId).map {
            GrantReview(it.property, it.reservation, it.changeId, it.room, it.assignmentVersion, false, it.generation)
        }
    }

    fun find(changeId: String): GrantReview? = (page(false, null, changeId) + page(true, null, changeId)).singleOrNull()

    fun collect(review: GrantReview): GrantEvidence? {
        val snapshot = source.grants(review.property, review.reservation) as? Snapshot.Complete ?: return null
        return GrantEvidence(
            snapshot.observedAt,
            snapshot.items.map { PriorGrant(it.grantId, it.roomId, it.assignmentVersion, it.status == "active") },
        )
    }

    fun existing(review: GrantReview) = state.existing(review)
}
