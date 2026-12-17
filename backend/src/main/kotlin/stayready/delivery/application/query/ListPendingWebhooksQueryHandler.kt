package stayready.delivery.application.query

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.Envelope
import stayready.shared.cqrs.application.QueryHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ListPendingWebhooksQueryHandler(
    private val port: PendingWebhookReadPort,
) : QueryHandler<ListPendingWebhooksQuery, List<Envelope>> {
    override fun execute(query: ListPendingWebhooksQuery): List<Envelope> = port.pending(query.subscriber, query.now, query.after)
}
