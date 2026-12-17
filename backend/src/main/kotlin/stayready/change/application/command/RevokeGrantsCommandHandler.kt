package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.support.GrantReviewSources
import stayready.change.domain.GrantReview
import stayready.change.domain.PriorGrant
import stayready.dispatch.application.Command
import stayready.dispatch.application.command.ScheduleOperationCommand
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RevokeGrantsCommandHandler(
    private val reviews: GrantReviewSources,
    private val commandBus: CommandBus,
    private val arrivalLock: ArrivalLock,
    private val clock: Clock,
    private val mapper: JsonMapper,
) : CommandHandler<RevokeGrantsCommand, RevokeGrantsResult> {
    override fun execute(command: RevokeGrantsCommand): RevokeGrantsResult {
        val (review, evidence) = command
        return arrivalLock.withArrivalLock(review.property, review.reservation) {
            if (reviews.find(review.changeId) != review) return@withArrivalLock RevokeGrantsResult.STALE
            val at = clock.instant()
            val targets = review.targets(evidence, at) ?: return@withArrivalLock RevokeGrantsResult.UNKNOWN
            if (targets.isEmpty()) return@withArrivalLock RevokeGrantsResult.CLEAR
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
        return commandBus.execute(
            ScheduleOperationCommand(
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
            ),
        )
    }
}
