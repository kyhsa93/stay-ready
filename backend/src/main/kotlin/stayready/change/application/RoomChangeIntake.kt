package stayready.change.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.EventStore
import stayready.delivery.application.HistoryEntry
import stayready.delivery.application.ReservationHistory
import stayready.platform.application.Transactions
import stayready.platform.application.fieldText
import stayready.platform.application.version
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class ChangeRequest(
    val property: String,
    val reservation: String,
    val version: Long,
    val problemId: String,
    val room: String?,
    val reason: String,
)

data class FaultRevocation(
    val property: String,
    val reservation: String,
    val changeId: String,
    val room: String,
    val assignmentVersion: Long,
)

interface ChangeIntakeStore {
    fun open(
        request: ChangeRequest,
        changeId: String,
        at: Instant,
    ): Boolean

    fun preApprovalRevocations(at: Instant): List<FaultRevocation>
}

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RoomChangeIntake(
    private val events: EventStore,
    private val changes: ChangeIntakeStore,
    private val history: ReservationHistory,
    private val mapper: JsonMapper,
    private val tx: Transactions,
    private val clock: Clock,
) {
    fun runNext(): Boolean =
        events.consumeReadiness("AssignmentProblemIdentified", clock.instant()) { event ->
            val data = mapper.readTree(event.json).required("data")
            val request =
                ChangeRequest(
                    event.propertyId,
                    data.fieldText("reservationId"),
                    requireNotNull(data.version("reservationVersion")),
                    data.fieldText("problemId"),
                    data.required("roomId").takeUnless { it.isNull }?.asString(),
                    data.fieldText("reasonCode"),
                )
            tx.withArrivalLock(request.property, request.reservation) {
                val changeId = UUID.randomUUID().toString()
                val now = clock.instant()
                if (changes.open(request, changeId, now)) {
                    history
                        .record(HistoryEntry(request.property, request.reservation, now, "room-change", "review", request.reason, changeId))
                }
            }
        }

    fun preApprovalRevocations() = changes.preApprovalRevocations(clock.instant())
}
