package stayready.delivery.application.query

import stayready.delivery.application.Envelope
import stayready.delivery.application.Subscriber
import stayready.platform.application.bus.Query

data class ListPendingWebhooksQuery(
    val subscriber: Subscriber,
) : Query<List<Envelope>>
