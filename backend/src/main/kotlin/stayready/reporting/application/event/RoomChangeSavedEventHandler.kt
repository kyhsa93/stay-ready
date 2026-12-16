package stayready.reporting.application.event
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import stayready.change.application.event.RoomChangeSavedEvent
import stayready.reporting.application.HistoryProjection
import stayready.reporting.application.HistoryRow

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RoomChangeSavedEventHandler(
    private val history: HistoryProjection,
) {
    @EventListener
    fun handle(event: RoomChangeSavedEvent) {
        with(event) {
            history.record(HistoryRow(property, reservation, at, kind, result, reason, changeId, operationKey))
        }
    }
}
