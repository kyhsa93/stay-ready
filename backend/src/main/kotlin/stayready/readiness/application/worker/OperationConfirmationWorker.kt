package stayready.readiness.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.application.event.OperationConfirmationEventHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationConfirmationWorker(
    private val webhooks: WebhookDeliveryWorker,
    private val handler: OperationConfirmationEventHandler,
) {
    fun runNext(): Boolean = webhooks.changeNext(handler::handle)
}
