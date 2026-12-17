package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.command.RecordOperationCommand
import stayready.dispatch.application.support.ConfirmationMatcher
import stayready.readiness.application.adapter.GetReservationResult
import stayready.readiness.application.command.RefreshSourceResult
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.EventHandler
import stayready.shared.http.application.fieldText
import stayready.shared.http.application.version
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationConfirmationEventHandler(
    private val confirmations: ConfirmationMatcher,
    private val commandBus: CommandBus,
    private val mapper: JsonMapper,
) : EventHandler<ExternalFactEvent> {
    override fun handle(event: ExternalFactEvent) {
        val confirmation = confirmations.match(event.event) ?: return
        if (corroborated(event)) commandBus.execute(RecordOperationCommand(confirmation.attempt, confirmation.outcome))
    }

    private fun corroborated(fact: ExternalFactEvent): Boolean {
        val data = mapper.readTree(fact.event.json).required("data")
        return when (val refresh = fact.refresh) {
            RefreshSourceResult.Versioned -> {
                true
            }

            is RefreshSourceResult.Grants -> {
                val status = if (fact.event.eventType == "AccessGrantPrepared") "active" else "revoked"
                refresh.current.items.any {
                    it.grantId == fact.sourceId && it.roomId == data.fieldText("roomId") &&
                        it.assignmentVersion == data.version("assignmentVersion") && it.status == status
                }
            }

            is RefreshSourceResult.Notices -> {
                refresh.current.items.any {
                    it.operationKey == data.fieldText("operationKey") && it.noticeId == fact.sourceId &&
                        it.assignmentVersion == data.version("assignmentVersion") && it.roomId == data.fieldText("roomId") &&
                        it.status == "succeeded"
                }
            }

            is RefreshSourceResult.Booking -> {
                val booking = (refresh.current as? GetReservationResult.Found)?.observation?.value ?: return false
                booking.status == "confirmed" && booking.assignmentVersion == data.version("assignmentVersion") &&
                    booking.assignments.isNotEmpty() && booking.assignments.all { it.roomId == data.fieldText("roomId") }
            }

            is RefreshSourceResult.Room -> {
                false
            }
        }
    }
}
