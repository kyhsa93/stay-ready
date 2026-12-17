package stayready

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import stayready.readiness.application.worker.OperationConfirmationWorker
import stayready.readiness.application.worker.WebhookDeliveryWorker
import stayready.reporting.application.worker.WorkflowWorker
import stayready.reporting.infrastructure.WorkflowScheduler
import stayready.shared.cqrs.application.CommandBus
import java.time.Clock

class WorkflowSchedulerTests {
    private inline fun <reified T> mock(): T = Mockito.mock(T::class.java)

    private val webhook = mock<WebhookDeliveryWorker>()
    private val confirmations = mock<OperationConfirmationWorker>()
    private var holdNext = false
    private val held = mutableListOf<Runnable>()
    private val worker =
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
            {
                if (holdNext) {
                    holdNext = false
                    held.add(it)
                } else {
                    it.run()
                }
            },
        )
    private val scheduler = WorkflowScheduler(worker)

    @Test
    fun idlePollResumesWithinFourTicksAndProgressRestoresFullRate() {
        Mockito.`when`(webhook.readinessNext()).thenReturn(false, true, true)
        repeat(4) { scheduler.poll() }
        Mockito.verify(webhook).readinessNext()
        repeat(2) { scheduler.poll() }
        Mockito.verify(webhook, Mockito.times(3)).readinessNext()
        Mockito.verify(confirmations, Mockito.times(3)).runNext()
    }

    @Test
    fun newActiveSlotWakesPreviousSlotImmediately() {
        Mockito.`when`(webhook.readinessNext()).thenReturn(true, false)
        Mockito.`when`(confirmations.runNext()).thenReturn(false, true)
        repeat(3) { scheduler.poll() }
        Mockito.verify(webhook, Mockito.times(3)).readinessNext()
        Mockito.verify(confirmations, Mockito.times(3)).runNext()
    }

    @Test
    fun drainDoesNotWaitForIdleSlots() {
        scheduler.poll()
        worker.drain(false)
        Mockito.verify(webhook, Mockito.times(4)).readinessNext()
    }

    @Test
    fun busySlotDoesNotDelayOtherSlots() {
        holdNext = true
        Mockito.`when`(confirmations.runNext()).thenReturn(true)
        repeat(5) { scheduler.poll() }
        Mockito.verify(confirmations, Mockito.times(5)).runNext()
        Mockito.verify(webhook, Mockito.times(5)).readinessNext()
        held.single().run()
    }

    @Test
    fun failedSlotDoesNotSlowOtherSlots() {
        Mockito.`when`(webhook.readinessNext()).thenThrow(IllegalStateException())
        Mockito.`when`(confirmations.runNext()).thenReturn(true)
        repeat(5) { scheduler.poll() }
        Mockito.verify(webhook, Mockito.times(2)).readinessNext()
        Mockito.verify(confirmations, Mockito.times(5)).runNext()
    }
}
