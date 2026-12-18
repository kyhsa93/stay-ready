package stayready.delivery.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionException
import stayready.delivery.application.event.RoomWebhookReceivedEvent
import stayready.delivery.domain.Receipt
import stayready.delivery.domain.StoredWebhook
import stayready.delivery.domain.WebhookReceipt
import stayready.delivery.domain.WebhookReceiptRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.cqrs.application.EventBus
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ReceiveWebhookCommandHandler(
    private val receipts: WebhookReceiptRepository,
    private val tx: Transactions,
    private val events: EventBus,
) : CommandHandler<ReceiveWebhookCommand, Receipt> {
    override fun execute(command: ReceiveWebhookCommand): Receipt =
        try {
            tx.write {
                val event = command.event
                var prior: StoredWebhook? = null
                var receipt: WebhookReceipt
                do {
                    receipt =
                        WebhookReceipt.receive(
                            event.producer,
                            event.eventId,
                            event.propertyId,
                            event.eventType,
                            event.json,
                            command.receivedAt,
                            prior,
                        )
                    if (receipt.decision != Receipt.ACCEPTED || receipts.saveWebhookReceipt(receipt)) break
                    prior = receipts.compareWebhook(event.producer, event.eventId, event.json)
                } while (true)
                if (receipt.decision == Receipt.ACCEPTED && event.producer == "housekeeping") {
                    events.publish(RoomWebhookReceivedEvent(event.propertyId, event.eventId, command.receivedAt))
                }
                receipt.decision
            }
        } catch (_: DataAccessException) {
            throw unavailable()
        } catch (_: TransactionException) {
            throw unavailable()
        }

    private fun unavailable() = ApiFailure(503, "inbox-unavailable", "이벤트를 저장할 수 없습니다.")
}
