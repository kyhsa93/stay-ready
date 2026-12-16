package stayready.reporting.application.event
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import stayready.dispatch.application.event.OperationTransitionedEvent
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationTransitionedEventHandler(
    private val history: HistoryProjection,
) {
    @EventListener
    fun handle(event: OperationTransitionedEvent) {
        with(event) {
            val row = HistoryRow(command.property, command.reservation, at, command.kind, status, reason, command.changeId, key)
            if (history.record(row) &&
                blockedStep != null
            ) {
                history.record(row.copy(kind = blockedStep, result = "blocked", reason = reason ?: status))
            }
        }
    }
}
