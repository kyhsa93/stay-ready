package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantReview
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckCommandHandler
import stayready.readiness.application.command.StartCheckResult

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class FinishChangeNoticeCommandHandler(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
    private val history: ReservationHistory,
    private val access: AccessPreparationState,
    private val checks: StartCheckCommandHandler,
) {
    fun execute(command: FinishChangeNoticeCommand) {
        val (review, key, reason, at) = command
        tx.withArrivalLock(review.property, review.reservation) {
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
            changes.saveWithHistory(change, history, at)
            if (failure == null) {
                val request =
                    StartCheckCommand(
                        change.property,
                        change.reservation,
                        "final",
                        noticeId = plan.noticeId,
                        assignmentVersion = review.version,
                    )
                check(checks.execute(request.copy(requestedAt = at)) is StartCheckResult.Started)
            }
        }
    }

    private fun change(review: GrantReview) =
        with(review) {
            changes.findRoomChanges(RoomChangeFindQuery(property, reservation, changeId = changeId)).singleOrNull()
        }
}
