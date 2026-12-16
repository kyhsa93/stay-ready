package stayready.delivery.application.query

import stayready.delivery.application.Subscriber

data class ListPendingWebhooksQuery(
    val subscriber: Subscriber,
)
