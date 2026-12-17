package stayready.reporting.infrastructure

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.SmartLifecycle
import org.springframework.stereotype.Component
import stayready.reporting.application.WorkflowTasks
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Component
class VirtualWorkflowTasks(
    @Value("\${WORKFLOW_SHUTDOWN_GRACE_MS:3000}") private val graceMillis: Long = 3000,
) : WorkflowTasks,
    SmartLifecycle,
    AutoCloseable {
    init {
        require(graceMillis in 0..30000) { "WORKFLOW_SHUTDOWN_GRACE_MS는 0~30000이어야 합니다" }
    }

    private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("stayready-workflow-", 0).factory())

    override fun execute(task: Runnable) = executor.execute(task)

    override fun accepting() = !executor.isShutdown

    override fun start() = Unit

    override fun isRunning() = !executor.isTerminated

    override fun stop() = close()

    override fun close() {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(graceMillis, TimeUnit.MILLISECONDS)) executor.shutdownNow()
        } catch (_: InterruptedException) {
            executor.shutdownNow()
            Thread.currentThread().interrupt()
        }
        executor.close()
    }
}
