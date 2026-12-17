package stayready

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import stayready.readiness.application.worker.OperationConfirmationWorker
import stayready.readiness.application.worker.WebhookDeliveryWorker
import stayready.reporting.application.worker.WorkflowWorker
import stayready.reporting.infrastructure.WorkflowScheduler
import stayready.shared.cqrs.application.CommandBus
import java.time.Clock

class ActiveSlotTests {
    private inline fun <reified T> mock(): T = Mockito.mock(T::class.java)

    @Test
    fun activeWebhookDoesNotPollIdleConfirmationAtFullRate() {
        val webhook = mock<WebhookDeliveryWorker>()
        val confirmations = mock<OperationConfirmationWorker>()
        Mockito.`when`(webhook.readinessNext()).thenReturn(true)
        val worker =
            WorkflowWorker(
                mock(),
                Clock.systemUTC(),
                webhook,
                confirmations,
                Mockito.mock(CommandBus::class.java) { false },
                mock(),
                mock(),
                mock(),
                mock(),
                mock(),
                { it.run() },
            )
        val scheduler = WorkflowScheduler(worker)
        repeat(20) { scheduler.poll() }
        Mockito.verify(webhook, Mockito.times(20)).readinessNext()
        Mockito.verify(confirmations, Mockito.atLeast(5)).runNext()
        Mockito.verify(confirmations, Mockito.atMost(6)).runNext()
    }
}
