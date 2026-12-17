package stayready

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import stayready.reporting.application.worker.WorkflowWorker
import stayready.reporting.infrastructure.WorkflowScheduler
import java.util.concurrent.CompletableFuture

class WorkflowSchedulerTests {
    @Test
    fun idlePollResumesWithinFourTicksAndProgressRestoresFullRate() {
        val worker = Mockito.mock(WorkflowWorker::class.java)
        val idle = CompletableFuture.completedFuture(false)
        val progress = CompletableFuture.completedFuture(true)
        Mockito
            .`when`(worker.poll())
            .thenReturn(listOf(idle, idle))
            .thenReturn(listOf(idle, progress))
        val scheduler = WorkflowScheduler(worker)
        repeat(4) { scheduler.poll() }
        Mockito.verify(worker).poll()
        scheduler.poll()
        Mockito.verify(worker, Mockito.times(2)).poll()
        scheduler.poll()
        Mockito.verify(worker, Mockito.times(3)).poll()
    }

    @Test
    fun busyOrFailedSlotDoesNotSlowOtherSlots() {
        val worker = Mockito.mock(WorkflowWorker::class.java)
        val slot = CompletableFuture<Boolean>()
        Mockito.`when`(worker.poll()).thenReturn(listOf(CompletableFuture.completedFuture(false), slot))
        val scheduler = WorkflowScheduler(worker)
        repeat(2) { scheduler.poll() }
        slot.completeExceptionally(IllegalStateException())
        scheduler.poll()
        Mockito.verify(worker, Mockito.times(3)).poll()
    }
}
