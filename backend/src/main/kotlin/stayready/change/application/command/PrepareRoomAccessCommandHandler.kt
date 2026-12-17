package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.dispatch.application.Command
import stayready.dispatch.application.OperationLedger
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PrepareRoomAccessCommandHandler(
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
    private val access: AccessPreparationState,
    private val ledger: OperationLedger,
    private val mapper: JsonMapper,
) : CommandHandler<PrepareRoomAccessCommand, Boolean> {
    override fun execute(command: PrepareRoomAccessCommand): Boolean {
        val (review, at) = command
        if (review.alreadyIssued) return false
        return arrivalLock.withArrivalLock(review.property, review.reservation) {
            val plan = access.find(review.changeId) ?: return@withArrivalLock false
            if (plan.review != review || !plan.needsScheduling()) return@withArrivalLock false
            if (!plan.preparing) {
                val change =
                    changes.findRoomChangeById(review.property, review.reservation, review.changeId) ?: return@withArrivalLock false
                if (!change.prepareAccess(review, at)) return@withArrivalLock false
                changes.saveRoomChange(change)
            }
            val body = mapper.writeValueAsString(plan.payload())
            val operation =
                Command(
                    review.property,
                    review.reservation,
                    "access-grant",
                    review.version,
                    review.room,
                    body,
                    review.changeId,
                    review.generation,
                )
            checkNotNull(ledger.schedule(operation, at))
            true
        } ?: false
    }
}
