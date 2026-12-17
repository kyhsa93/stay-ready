package stayready

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import stayready.delivery.application.EventStore
import stayready.reporting.application.worker.WorkflowWorker
import stayready.reporting.infrastructure.VirtualWorkflowTasks
import stayready.shared.cqrs.application.CommandBus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

class WorkflowWorkerTests {
    private inline fun <reified T : Any> mock(): T = Mockito.mock(T::class.java)

    @Test
    fun relayRunsOnWorkflowThread() {
        val now = Instant.EPOCH
        val thread = CompletableFuture<Thread>()
        val events = mock<EventStore>()
        Mockito.`when`(events.relayNext(now)).thenAnswer {
            thread.complete(Thread.currentThread())
            false
        }
        VirtualWorkflowTasks().use { tasks ->
            val worker =
                WorkflowWorker(
                    events,
                    Clock.fixed(now, ZoneOffset.UTC),
                    mock(),
                    mock(),
                    Mockito.mock(CommandBus::class.java) { false },
                    mock(),
                    mock(),
                    mock(),
                    mock(),
                    mock(),
                    tasks,
                )
            worker.poll().first().get(5, TimeUnit.SECONDS)
            val actual = thread.get(5, TimeUnit.SECONDS)
            assertTrue(actual.isVirtual)
            assertTrue(actual.name.startsWith("stayready-workflow-"))
        }
    }
}
