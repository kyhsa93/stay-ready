package stayready.change.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.RevokeGrantsCommand
import stayready.change.application.command.RevokeGrantsCommandHandler
import stayready.change.application.command.RevokeGrantsResult
import stayready.change.application.support.GrantReviewSources
import stayready.change.domain.GrantReview
import stayready.platform.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GrantReviewWorker(
    private val reviews: GrantReviewSources,
    private val revoke: RevokeGrantsCommandHandler,
    private val tx: Transactions,
) {
    fun runNext(onCleared: (GrantReview) -> Boolean = { false }) =
        reviews.pending().any {
            val result = scan(it, onCleared)
            result == RevokeGrantsResult.SCHEDULED || result == RevokeGrantsResult.ADVANCED
        }

    fun review(
        changeId: String,
        onCleared: (GrantReview) -> Boolean = { false },
    ): RevokeGrantsResult {
        val basis = reviews.pending().singleOrNull { it.changeId == changeId } ?: return RevokeGrantsResult.STALE
        return scan(basis, onCleared)
    }

    private fun scan(
        review: GrantReview,
        onCleared: (GrantReview) -> Boolean,
    ): RevokeGrantsResult {
        val evidence = reviews.collect(review)
        return tx.withArrivalLock(review.property, review.reservation) {
            val result = revoke.execute(RevokeGrantsCommand(review, evidence))
            if (result != RevokeGrantsResult.CLEAR || !review.confirmed) return@withArrivalLock result
            val issued = requireNotNull(evidence).grants.any { it.version == review.version }
            if (onCleared(review.copy(alreadyIssued = issued))) RevokeGrantsResult.ADVANCED else result
        } ?: RevokeGrantsResult.STALE
    }
}
