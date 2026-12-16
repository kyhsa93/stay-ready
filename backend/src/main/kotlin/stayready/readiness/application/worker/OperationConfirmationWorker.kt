package stayready.readiness.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class OperationConfirmationWorker(
    private val webhooks: WebhookDeliveryWorker,
) {
    fun runNext(): Boolean = webhooks.changeNext()
}
