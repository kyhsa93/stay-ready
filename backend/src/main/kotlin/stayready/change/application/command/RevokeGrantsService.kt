package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.query.GetGrantReviewsService
import stayready.change.domain.GrantReview
import stayready.change.domain.PriorGrant
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationLedger
import stayready.platform.application.Transactions
import stayready.platform.application.fieldText
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RevokeGrantsService(
    private val reviews: GetGrantReviewsService,
    private val ledger: OperationLedger,
    private val tx: Transactions,
    private val clock: Clock,
    private val mapper: JsonMapper,
) : DispatchGuard {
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
            if (review !in reviews.pending()) return@withArrivalLock RevokeGrantsResult.STALE
            val at = clock.instant()
            val targets = review.targets(evidence, at) ?: return@withArrivalLock RevokeGrantsResult.UNKNOWN
            if (targets.isEmpty()) {
                val issued = requireNotNull(evidence).grants.any { it.version == review.version }
                return@withArrivalLock if (review.confirmed && onCleared(review.copy(alreadyIssued = issued))) {
                    RevokeGrantsResult.ADVANCED
                } else {
                    RevokeGrantsResult.CLEAR
                }
            }
            val existing = reviews.existing(review)
            var scheduled = false
            for (grant in targets) {
                if (grant.version to grant.id in existing) continue
                if (schedule(review, grant, at) != null) scheduled = true
            }
            if (scheduled) RevokeGrantsResult.SCHEDULED else RevokeGrantsResult.WAITING
        } ?: RevokeGrantsResult.STALE
    }

    private fun schedule(
        review: GrantReview,
        grant: PriorGrant,
        at: Instant,
    ): String? {
        val json =
            mapper.writeValueAsString(
                mapOf(
                    "reservationId" to review.reservation,
                    "assignmentVersion" to grant.version,
                    "grantId" to grant.id,
                    "roomId" to grant.room,
                ),
            )
        return ledger
            .schedule(
                Command(
                    review.property,
                    review.reservation,
                    "access-revocation",
                    grant.version,
                    grant.id,
                    json,
                    review.changeId,
                    review.generation,
                ),
                at,
            )
    }

    private fun current(command: Command) =
        reviews.pending().singleOrNull {
            it.changeId == command.changeId && it.property == command.property && it.reservation == command.reservation
        }

    override fun prepare(attempt: Attempt): Boolean {
        val command = attempt.command
        if (command.kind != "access-revocation") return true
        val review = current(command) ?: return false
        if (command.generation != null && command.generation != review.generation) return false
        val evidence = reviews.collect(review)
        val room = mapper.readTree(command.json).fieldText("roomId")
        return review.targets(evidence, clock.instant())?.any {
            it.id == command.target && it.version == command.basis && it.room == room
        } == true
    }

    override fun eligible(command: Command): Boolean {
        if (command.kind != "access-revocation") return true
        val room = mapper.readTree(command.json).fieldText("roomId")
        return current(command)?.needsRevocation(command.basis, room) == true
    }
}
