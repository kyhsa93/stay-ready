package stayready.delivery.domain

interface WebhookReceiptRepository {
    fun saveWebhookReceipt(receipt: WebhookReceipt): Boolean

    fun compareWebhook(
        producer: String,
        eventId: String,
        json: String,
    ): StoredWebhook
}
