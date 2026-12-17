package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.stereotype.Component
import stayready.reporting.application.worker.WorkflowWorker
import java.util.concurrent.CompletableFuture

@Component
@ConditionalOnBooleanProperty(name = ["stayready.workflow.enabled"], matchIfMissing = true)
@ConditionalOnProperty(name = ["MYSQL_HOST", "E2E_URLS"])
class WorkflowScheduler(
    private val worker: WorkflowWorker,
) {
    private var previous = emptyList<CompletableFuture<Boolean>>()
    private var idleTicks = 0

    @Bean
    fun workflowTimer() =
        ThreadPoolTaskScheduler().apply {
            setThreadNamePrefix("stayready-workflow-timer-")
        }

    @Scheduled(scheduler = "workflowTimer", fixedDelay = 120)
    fun poll() {
        if (previous.isNotEmpty() &&
            previous.all { it.isDone && !it.isCompletedExceptionally && !it.getNow(false) }
        ) {
            if (++idleTicks < 4) return
        }
        idleTicks = 0
        previous = worker.poll()
    }
}
