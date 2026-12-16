package stayready.change.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.support.GrantReviewSources
import stayready.change.domain.GrantReview
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AccessGrantGuard(
    private val reviews: GrantReviewSources,
    private val access: AccessPreparationState,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : DispatchGuard {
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
}
