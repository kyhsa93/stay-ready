package stayready.change.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.RevokeGrantsCommand
import stayready.change.application.command.RevokeGrantsResult
import stayready.change.application.support.GrantReviewSources
import stayready.change.domain.GrantReview
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class GrantReviewWorker(
    private val reviews: GrantReviewSources,
    private val commandBus: CommandBus,
    private val arrivalLock: ArrivalLock,
) {
    private val cursors = mutableMapOf<Boolean, String>()
    private var confirmedFirst = true
    private val attempted = linkedMapOf<GrantReview, Long>()

    private val scanLock = ReentrantLock()

    fun runNext(onCleared: (GrantReview) -> Boolean = { false }): Boolean =
        scanLock.withLock {
            confirmedFirst = !confirmedFirst
            for (confirmed in listOf(confirmedFirst, !confirmedFirst)) {
                val page = reviews.page(confirmed, cursors[confirmed])
                for (candidate in page) {
                    cursors[confirmed] = candidate.changeId
                    val now = System.nanoTime()
                    if (attempted[candidate]?.let { now - it < 300_000_000L } == true) continue
                    attempted.remove(candidate)
                    attempted[candidate] = now
                    if (attempted.size > 128) attempted.remove(attempted.keys.first())
                    val result = scan(candidate, onCleared)
                    if (result == RevokeGrantsResult.SCHEDULED || result == RevokeGrantsResult.ADVANCED) {
                        attempted.remove(candidate)
                        if (candidate === page.last() && page.size < 16) cursors.remove(confirmed)
                        return true
                    }
                }
                if (page.size < 16) cursors.remove(confirmed)
            }
            return false
        }

    fun review(
        changeId: String,
        onCleared: (GrantReview) -> Boolean = { false },
    ): RevokeGrantsResult {
        val basis = reviews.find(changeId) ?: return RevokeGrantsResult.STALE
        return scan(basis, onCleared)
    }

    private fun scan(
        review: GrantReview,
        onCleared: (GrantReview) -> Boolean,
    ): RevokeGrantsResult {
        val evidence = reviews.collect(review)
        return arrivalLock.withArrivalLock(review.property, review.reservation) {
            val result = commandBus.execute(RevokeGrantsCommand(review, evidence))
            if (result != RevokeGrantsResult.CLEAR || !review.confirmed) return@withArrivalLock result
            val issued = requireNotNull(evidence).grants.any { it.version == review.version }
            if (onCleared(review.copy(alreadyIssued = issued))) RevokeGrantsResult.ADVANCED else result
        } ?: RevokeGrantsResult.STALE
    }
}
