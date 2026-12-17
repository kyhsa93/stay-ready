package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantReview
import stayready.change.domain.RoomChangeRepository
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckResult
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class FinishChangeNoticeCommandHandler(
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
    private val access: AccessPreparationState,
    private val commandBus: CommandBus,
) : CommandHandler<FinishChangeNoticeCommand, Unit> {
    override fun execute(command: FinishChangeNoticeCommand) {
        val (review, key, reason, at) = command
        arrivalLock.withArrivalLock(review.property, review.reservation) {
            val plan =
                access.prepared().singleOrNull {
                    it.review == review && it.noticeKey == key && it.noticeOwner == review.changeId
                } ?: return@withArrivalLock
            val failure =
                when (plan.noticeStatus) {
                    "succeeded" -> null
                    "permanent-failure" -> reason ?: "permanent-failure"
                    else -> return@withArrivalLock
                }
            val change = change(review) ?: return@withArrivalLock
            if (!change.finishNotice(review, plan.noticeId, failure, at)) return@withArrivalLock
            changes.saveRoomChange(change)
            if (failure == null) {
                check(
                    commandBus.execute(
                        StartCheckCommand(
                            change.property,
                            change.reservation,
                            "final",
                            noticeId = plan.noticeId,
                            assignmentVersion = review.version,
                            requestedAt = at,
                        ),
                    ) is StartCheckResult.Started,
                )
            }
        }
    }

    private fun change(review: GrantReview) =
        with(review) {
            changes.findRoomChangeById(property, reservation, changeId)
        }
}
