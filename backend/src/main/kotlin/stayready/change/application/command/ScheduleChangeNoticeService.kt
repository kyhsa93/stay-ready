package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantReview
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.ReservationHistory
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.command.BuildGuestNoticeService
import stayready.platform.application.Transactions
import stayready.readiness.application.command.VerifyGuestNoticeService
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleChangeNoticeService(
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
    private val history: ReservationHistory,
    private val access: AccessPreparationState,
    private val ledger: OperationLedger,
    private val commands: BuildGuestNoticeService,
    private val verify: VerifyGuestNoticeService,
    private val finish: FinishChangeNoticeService,
    private val clock: Clock,
) {
    fun execute(command: ScheduleChangeNoticeCommand): Boolean {
        val plan = command.plan
        val review = plan.review
        val status = plan.noticeStatus
        if (plan.dispatching && plan.noticeGeneration == review.generation) return false
        val operation =
            commands.create(review.property, review.reservation, review.version, review.room, review.changeId, review.generation)
        if (status == null && !verify.ready(operation, plan.grantId, null, false)) return false
        return tx.withArrivalLock(review.property, review.reservation) {
            if (plan !in access.prepared()) return@withArrivalLock false
            val now = clock.instant()
            val change = change(review) ?: return@withArrivalLock false
            if (!plan.dispatching) {
                if (!change.dispatchNotice(review, now)) return@withArrivalLock false
                changes.saveWithHistory(change, history, now)
            }
            val key = checkNotNull(ledger.schedule(operation, now))
            if (status == "succeeded" || status == "permanent-failure") {
                finish.execute(FinishChangeNoticeCommand(review, key, null, now))
            }
            true
        } ?: false
    }

    private fun change(review: GrantReview) =
        with(review) {
            changes.findRoomChanges(RoomChangeFindQuery(property, reservation, changeId = changeId)).singleOrNull()
        }
}
