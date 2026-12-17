package stayready.delivery.application.query

import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import stayready.shared.cqrs.application.Query
import java.time.Instant

data class ListPendingWebhooksQuery(
    val subscriber: Subscriber,
    val now: Instant,
    val after: Envelope? = null,
) : Query<List<Envelope>>
