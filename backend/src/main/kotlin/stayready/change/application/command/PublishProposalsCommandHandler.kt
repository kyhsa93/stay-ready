package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class PublishProposalsCommandHandler(
    private val store: ProposalState,
    private val changes: RoomChangeRepository,
    private val tx: Transactions,
    private val history: ReservationHistory,
    private val clock: Clock,
) {
    fun execute(command: PublishProposalsCommand): Boolean {
        val (basis, evidence) = command
        require(evidence.request == basis.request)
        val property = basis.request.propertyId
        return tx.withArrivalLock(property, basis.reservation) {
            val at = clock.instant()
            if (!store.lock(basis, at)) return@withArrivalLock false
            val query = RoomChangeFindQuery(property, basis.reservation, changeId = basis.changeId)
            val change = changes.findRoomChanges(query).singleOrNull() ?: return@withArrivalLock false
            if (change.version != basis.changeRevision) return@withArrivalLock false
            val plan = change.recommend(evidence, basis.version, at) ?: return@withArrivalLock false
            changes.saveRoomChange(change)

            fun record(
                result: String,
                reason: String?,
            ) {
                history.record(HistoryEntry(property, basis.reservation, at, "room-proposal", result, reason, basis.changeId))
            }
            plan.invalidations.forEach { (id, reason) -> record("invalidated", "$id $reason") }
            plan.additions.forEach { record("pending", "${it.id} ${it.room}") }
            if (plan.blockedReason != null) {
                record("blocked", plan.blockedReason)
            } else if (basis.blockedReason != null) {
                record("review", null)
            }
            true
        } ?: false
    }
}
