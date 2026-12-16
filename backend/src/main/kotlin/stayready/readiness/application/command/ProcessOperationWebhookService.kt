package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.command.MatchConfirmationService
import stayready.dispatch.application.command.RecordOperationService
import stayready.platform.application.fieldText
import stayready.platform.application.version
import stayready.readiness.application.adapter.GetReservationResult
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ProcessOperationWebhookService(
    private val webhooks: DispatchWebhookService,
    private val confirmations: MatchConfirmationService,
    private val results: RecordOperationService,
    private val mapper: JsonMapper,
) {
    fun runNext(alsoApply: (ExternalFact) -> Unit = {}): Boolean =
        webhooks.changeNext { fact ->
            val confirmation = confirmations.match(fact.event)
            if (confirmation != null && corroborated(fact)) results.accept(confirmation.attempt, confirmation.outcome)
            alsoApply(fact)
        }

    private fun corroborated(fact: ExternalFact): Boolean {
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
