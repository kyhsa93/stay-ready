package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.application.event.CheckConcludedEvent
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow
import stayready.shared.cqrs.application.EventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CheckConcludedEventHandler(
    private val history: HistoryProjection,
) : EventHandler<CheckConcludedEvent> {
    override fun handle(event: CheckConcludedEvent) {
        with(event) {
            history
                .appendCheck(
                    HistoryRow(property, reservation, at, "recheck", result, reason),
                    scheduled && result !in setOf("failed", "superseded"),
                )
        }
    }
}
