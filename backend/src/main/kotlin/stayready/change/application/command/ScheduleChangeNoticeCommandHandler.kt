package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.GrantReview
import stayready.change.domain.RoomChangeRepository
import stayready.dispatch.application.OperationLedger
import stayready.dispatch.application.support.GuestNoticeFactory
import stayready.readiness.application.support.GuestNoticeVerifier
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleChangeNoticeCommandHandler(
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
    private val access: AccessPreparationState,
    private val ledger: OperationLedger,
    private val commands: GuestNoticeFactory,
    private val verify: GuestNoticeVerifier,
    private val commandBus: CommandBus,
    private val clock: Clock,
) : CommandHandler<ScheduleChangeNoticeCommand, Boolean> {
    override fun execute(command: ScheduleChangeNoticeCommand): Boolean {
        val plan = command.plan
        val review = plan.review
        val status = plan.noticeStatus
        if (plan.dispatching && plan.noticeGeneration == review.generation) return false
        val operation =
            commands.create(review.property, review.reservation, review.version, review.room, review.changeId, review.generation)
        if (status == null && !verify.ready(operation, plan.grantId, null, false)) return false
        return arrivalLock.withArrivalLock(review.property, review.reservation) {
            if (plan !in access.prepared()) return@withArrivalLock false
            val now = clock.instant()
            val change = change(review) ?: return@withArrivalLock false
            if (!plan.dispatching) {
                if (!change.dispatchNotice(review, now)) return@withArrivalLock false
                changes.saveRoomChange(change)
            }
            val key = checkNotNull(ledger.schedule(operation, now))
            if (status == "succeeded" || status == "permanent-failure") {
                commandBus.execute(FinishChangeNoticeCommand(review, key, null, now))
            }
            true
        } ?: false
    }

    private fun change(review: GrantReview) =
        with(review) {
            changes.findRoomChangeById(property, reservation, changeId)
        }
}
