package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantReview
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.OperationEffect
import stayready.dispatch.application.Outcome
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PrepareAccessService(
    private val prepare: PrepareRoomAccessService,
    private val fail: FailRoomAccessService,
    private val revocations: RevokeGrantsService,
    private val reviews: GetGrantReviewsService,
    private val access: AccessPreparationState,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : DispatchGuard,
    OperationEffect {
    fun runNext() = revocations.runNext { prepare.execute(PrepareRoomAccessCommand(it, clock.instant())) }

    private fun current(command: Command): GrantReview? {
        val plan = access.find(command.changeId ?: return null) ?: return null
        val review = plan.review
        if (!plan.preparing || review.property != command.property || review.reservation != command.reservation ||
            review.version != command.basis || review.room != command.target || review.generation != command.generation
        ) {
            return null
        }
        return review.takeIf { mapper.readTree(command.json) == mapper.readTree(mapper.writeValueAsString(plan.payload())) }
    }

    override fun prepare(attempt: Attempt): Boolean {
        if (attempt.command.kind != "access-grant") return true
        val review = current(attempt.command) ?: return false
        val evidence = reviews.collect(review) ?: return false
        return review.targets(evidence, clock.instant())?.isEmpty() == true && evidence.grants.none { it.version == review.version }
    }

    override fun eligible(command: Command) = command.kind != "access-grant" || current(command) != null

    override fun reconcile(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        val command = attempt.command
        if (command.kind != "access-grant" || outcome.status != "permanent-failure") return
        val review = access.find(command.changeId ?: return)?.review ?: return
        if (review.room == command.target && review.version == command.basis) apply(attempt, outcome, at)
    }

    override fun apply(
        attempt: Attempt,
        outcome: Outcome,
        at: Instant,
    ) {
        val command = attempt.command
        if (command.kind != "access-grant" || outcome.status != "permanent-failure") return
        val id = command.changeId ?: return
        fail.execute(
            FailRoomAccessCommand(
                command.property,
                command.reservation,
                id,
                command.basis,
                command.target,
                outcome.reason ?: "permanent-failure",
                at,
            ),
        )
    }
}
