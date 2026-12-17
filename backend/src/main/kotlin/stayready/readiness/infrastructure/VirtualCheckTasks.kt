package stayready.readiness.infrastructure

import org.springframework.stereotype.Component
import stayready.readiness.application.CheckTasks
import java.util.concurrent.Executors

@Component
class VirtualCheckTasks :
    CheckTasks,
    AutoCloseable {
    private val executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("stayready-check-", 0).factory())

    override fun execute(task: Runnable) = executor.execute(task)

    override fun close() {
        executor.shutdownNow()
        executor.close()
    }
}
