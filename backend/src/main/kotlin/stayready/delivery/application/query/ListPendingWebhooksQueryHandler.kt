package stayready.delivery.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListPendingWebhooksQueryHandler(
    private val port: PendingWebhookReadPort,
) {
    fun execute(query: ListPendingWebhooksQuery): List<Envelope> = port.pending(query.subscriber)
}
