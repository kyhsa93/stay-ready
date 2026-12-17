package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeRepository
import stayready.shared.arrival.application.ArrivalLock
import stayready.shared.cqrs.application.CommandHandler
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PublishProposalsCommandHandler(
    private val store: ProposalState,
    private val changes: RoomChangeRepository,
    private val arrivalLock: ArrivalLock,
    private val clock: Clock,
) : CommandHandler<PublishProposalsCommand, Boolean> {
    override fun execute(command: PublishProposalsCommand): Boolean {
        val (basis, evidence) = command
        require(evidence.request == basis.request)
        val property = basis.request.propertyId
        return arrivalLock.withArrivalLock(property, basis.reservation) {
            val at = clock.instant()
            if (!store.lock(basis, at)) return@withArrivalLock false
            val change = changes.findRoomChangeById(property, basis.reservation, basis.changeId) ?: return@withArrivalLock false
            if (change.version != basis.changeRevision) return@withArrivalLock false
            change.recommend(evidence, basis.version, at) ?: return@withArrivalLock false
            changes.saveRoomChange(change)

            true
        } ?: false
    }
}
