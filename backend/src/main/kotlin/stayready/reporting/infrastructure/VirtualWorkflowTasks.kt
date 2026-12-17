package stayready.reporting.infrastructure

import org.springframework.stereotype.Component
import stayready.reporting.application.WorkflowTasks
import java.util.concurrent.Executors

@Component
class VirtualWorkflowTasks :
    WorkflowTasks,
    AutoCloseable {
    private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("stayready-workflow-", 0).factory())

    override fun execute(task: Runnable) = executor.execute(task)

    override fun close() {
        executor.shutdownNow()
        executor.close()
    }
}
