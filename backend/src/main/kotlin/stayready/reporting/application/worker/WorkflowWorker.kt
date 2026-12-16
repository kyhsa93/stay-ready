package stayready.reporting.application.worker

import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.worker.AccessPreparationWorker
import stayready.change.application.worker.AssignmentProblemWorker
import stayready.change.application.worker.ChangeNoticeWorker
import stayready.change.application.worker.FinalCheckWorker
import stayready.change.application.worker.ProposalRefreshWorker
import stayready.delivery.application.EventStore
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.dispatch.application.command.ExecuteOperationCommandHandler
import stayready.readiness.application.command.ExecuteCheckCommand
import stayready.readiness.application.command.ExecuteCheckCommandHandler
import stayready.readiness.application.worker.OperationConfirmationWorker
import stayready.readiness.application.worker.WebhookDeliveryWorker
import stayready.reporting.application.control.LocalControls
import java.time.Clock
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST", "E2E_URLS"])
class WorkflowWorker(
    events: EventStore,
    clock: Clock,
    webhooks: WebhookDeliveryWorker,
    confirmations: OperationConfirmationWorker,
    checks: ExecuteCheckCommandHandler,
    operations: ExecuteOperationCommandHandler,
    problems: AssignmentProblemWorker,
    proposals: ProposalRefreshWorker,
    access: AccessPreparationWorker,
    notices: ChangeNoticeWorker,
    finals: FinalCheckWorker,
    private val controls: LocalControls? = null,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val revision = AtomicLong()
    private val jobs =
        listOf<() -> Boolean>(
            { events.relayNext(clock.instant()) },
            { controls?.enabled("readiness") != false && webhooks.readinessNext() },
            { changeEnabled() && confirmations.runNext() },
            { changeEnabled() && problems.runNext() },
            { changeEnabled() && finals.runNext() },
            proposals::runNext,
            access::runNext,
            notices::runNext,
            { checks.execute(ExecuteCheckCommand()) },
            { checks.execute(ExecuteCheckCommand()) },
            { operations.execute(ExecuteOperationCommand()) },
            { operations.execute(ExecuteOperationCommand()) },
        )
    private val tasks = Array(jobs.size) { CompletableFuture.completedFuture(false) }

    @Volatile
    private var started = controls == null

    fun activate() {
        started = true
    }

    private fun changeEnabled() = controls?.enabled("room-change") != false

    @Synchronized
    fun poll(): List<CompletableFuture<Boolean>> {
        if (started) {
            jobs.forEachIndexed { i, job ->
                if (tasks[i].isDone) {
                    tasks[i] =
                        CompletableFuture.supplyAsync({
                            try {
                                val changed = job()
                                if (changed) revision.incrementAndGet()
                                changed
                            } catch (e: RuntimeException) {
                                log.error("작업 처리 실패", e)
                                false
                            }
                        }, executor)
                }
            }
        }
        return tasks.toList()
    }

    fun drain(runnableOnly: Boolean) {
        activate()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        var idle = 0
        while (idle < 3) {
            val before = revision.get()
            val work = poll()
            TimeUnit.MILLISECONDS.sleep(100)
            idle = if (before == revision.get() && (runnableOnly || work.all { it.isDone })) idle + 1 else 0
            check(System.nanoTime() < deadline)
        }
    }

    @PreDestroy
    fun stop() {
        executor.shutdownNow()
    }
}
