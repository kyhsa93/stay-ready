package stayready.reporting.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.RoomWebhookReceivedEvent
import stayready.reporting.application.HistoryProjection
import stayready.shared.cqrs.application.EventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RoomHistoryEventHandler(
    private val history: HistoryProjection,
) : EventHandler<RoomWebhookReceivedEvent> {
    override fun handle(event: RoomWebhookReceivedEvent) {
        history.linkRoom(event.propertyId, event.eventId, event.receivedAt)
    }
}
