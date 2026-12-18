package stayready.change.application.guard

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.AccessPreparationState
import stayready.change.application.command.RecoveryState
import stayready.change.application.support.GrantReviewSources
import stayready.change.domain.GrantReview
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchGuard
import stayready.dispatch.application.restores
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.adapter.PmsAdapter
import stayready.shared.integration.application.HousekeepingSource
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AccessGrantGuard(
    private val reviews: GrantReviewSources,
    private val access: AccessPreparationState,
    private val mapper: JsonMapper,
    private val clock: Clock,
    private val recovery: RecoveryState,
    private val pms: PmsAdapter,
    private val housekeeping: HousekeepingSource,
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

    private fun restored(
        command: Command,
        collect: Boolean,
    ): Boolean {
        val plan = recovery.current(command.property, command.reservation, clock.instant()) ?: return false
        val review = plan.review
        if (!plan.cleared || review.changeId != command.changeId || review.generation != command.generation ||
            review.version != command.basis || !command.restores(review.room) ||
            mapper.readTree(command.json) != mapper.readTree(mapper.writeValueAsString(plan.payload()))
        ) {
            return false
        }
        if (!collect) return true
        val booking = pms.reservation(review.property, review.reservation) as? GetReservationResult.Found ?: return false
        val condition = housekeeping.condition(review.property, review.room) ?: return false
        val evidence = reviews.collect(review) ?: return false
        val now = clock.instant()
        return booking.matches(
            review.reservation,
            plan.reservationVersion,
            review.version,
            review.room,
            plan.start,
            plan.end,
            plan.zone,
            now,
        ) &&
            condition.propertyId == review.property && condition.roomId == review.room && !condition.outOfService && condition.cleaned &&
            condition.inspected && condition.observedAt <= now && condition.observedAt > now.minusSeconds(120) &&
            review.targets(evidence, now)?.isEmpty() == true && evidence.grants.none { it.active } &&
            evidence.grants
                .filter { it.version == review.version && it.room == review.room }
                .map { it.id }
                .containsAll(plan.revocations.keys)
    }

    override fun prepare(attempt: Attempt): Boolean {
        if (attempt.command.kind != "access-grant") return true
        val review = current(attempt.command) ?: return restored(attempt.command, true)
        val evidence = reviews.collect(review) ?: return false
        return review.targets(evidence, clock.instant())?.isEmpty() == true && evidence.grants.none { it.version == review.version }
    }

    override fun eligible(command: Command) = command.kind != "access-grant" || current(command) != null || restored(command, false)
}
