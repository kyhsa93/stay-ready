package stayready.change.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.query.ChangeIntakeQuery
import stayready.change.application.query.RoomChangeBasis
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository
import stayready.delivery.application.EventStore
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions
import stayready.platform.application.fieldText
import stayready.platform.application.version
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class StartRoomChangeService(
    private val events: EventStore,
    private val eligibility: ChangeIntakeQuery,
    private val changes: RoomChangeRepository,
    private val history: ReservationHistory,
    private val mapper: JsonMapper,
    private val tx: Transactions,
    private val clock: Clock,
) {
    fun runNext(): Boolean =
        events.consumeReadiness("AssignmentProblemIdentified", clock.instant()) { event ->
            val data = mapper.readTree(event.json).required("data")
            val request =
                RoomChangeBasis(
                    event.propertyId,
                    data.fieldText("reservationId"),
                    requireNotNull(data.version("reservationVersion")),
                    data.fieldText("problemId"),
                    data.required("roomId").takeUnless { it.isNull }?.asString(),
                    data.fieldText("reasonCode"),
                )
            tx.withArrivalLock(request.property, request.reservation) {
                val now = clock.instant()
                val query = RoomChangeFindQuery(request.property, request.reservation, request.problemId)
                if (changes.findRoomChanges(query).isNotEmpty() || !eligibility.current(request, now)) return@withArrivalLock
                val change = RoomChange.create(request.property, request.reservation, request.problemId, request.room, now)
                changes.saveRoomChange(change)
                history
                    .record(
                        HistoryEntry(change.property, change.reservation, now, "room-change", change.stage.code, request.reason, change.id),
                    )
            }
        }
}
