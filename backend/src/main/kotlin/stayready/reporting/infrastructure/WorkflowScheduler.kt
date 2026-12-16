package stayready.reporting.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import stayready.reporting.application.worker.WorkflowWorker

@Component
@ConditionalOnBooleanProperty(name = ["stayready.workflow.enabled"], matchIfMissing = true)
@ConditionalOnProperty(name = ["MYSQL_HOST", "E2E_URLS"])
class WorkflowScheduler(
    private val worker: WorkflowWorker,
) {
    @Scheduled(fixedDelay = 120)
    fun poll() {
        worker.poll()
    }
}
