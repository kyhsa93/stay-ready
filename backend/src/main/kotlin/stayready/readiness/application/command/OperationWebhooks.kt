package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.command.OperationResults
import stayready.dispatch.application.query.CommandConfirmations
import stayready.platform.application.fieldText
import stayready.platform.application.version
import stayready.readiness.application.query.ReservationResult
import tools.jackson.databind.json.JsonMapper

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationWebhooks(
    private val webhooks: WebhookDispatch,
    private val confirmations: CommandConfirmations,
    private val results: OperationResults,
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
            SourceRefresh.Versioned -> {
                true
            }

            is SourceRefresh.Grants -> {
                val status = if (fact.event.eventType == "AccessGrantPrepared") "active" else "revoked"
                refresh.current.items.any {
                    it.grantId == fact.sourceId && it.roomId == data.fieldText("roomId") &&
                        it.assignmentVersion == data.version("assignmentVersion") && it.status == status
                }
            }

            is SourceRefresh.Notices -> {
                refresh.current.items.any {
                    it.operationKey == data.fieldText("operationKey") && it.noticeId == fact.sourceId &&
                        it.assignmentVersion == data.version("assignmentVersion") && it.roomId == data.fieldText("roomId") &&
                        it.status == "succeeded"
                }
            }

            is SourceRefresh.Booking -> {
                val booking = (refresh.current as? ReservationResult.Found)?.observation?.value ?: return false
                booking.status == "confirmed" && booking.assignmentVersion == data.version("assignmentVersion") &&
                    booking.assignments.isNotEmpty() && booking.assignments.all { it.roomId == data.fieldText("roomId") }
            }

            is SourceRefresh.Room -> {
                false
            }
        }
    }
}
