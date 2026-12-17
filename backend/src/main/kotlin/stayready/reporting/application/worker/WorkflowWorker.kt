package stayready.reporting.application.worker

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.worker.AccessPreparationWorker
import stayready.change.application.worker.AssignmentProblemWorker
import stayready.change.application.worker.ChangeNoticeWorker
import stayready.change.application.worker.FinalCheckWorker
import stayready.change.application.worker.ProposalRefreshWorker
import stayready.delivery.application.EventStore
import stayready.dispatch.application.command.ExecuteOperationCommand
import stayready.readiness.application.command.ExecuteCheckCommand
import stayready.readiness.application.worker.OperationConfirmationWorker
import stayready.readiness.application.worker.WebhookDeliveryWorker
import stayready.reporting.application.WorkflowTasks
import stayready.reporting.application.control.LocalControls
import stayready.shared.cqrs.application.CommandBus
import java.time.Clock
import java.util.concurrent.CompletableFuture
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST", "E2E_URLS"])
class WorkflowWorker(
    events: EventStore,
    clock: Clock,
    webhooks: WebhookDeliveryWorker,
    confirmations: OperationConfirmationWorker,
    private val commandBus: CommandBus,
    problems: AssignmentProblemWorker,
    proposals: ProposalRefreshWorker,
    access: AccessPreparationWorker,
    notices: ChangeNoticeWorker,
    finals: FinalCheckWorker,
    private val executor: WorkflowTasks,
    private val controls: LocalControls? = null,
    @Value("\${WORKFLOW_RELAY_SLOTS:2}") relaySlots: Int = 2,
    @Value("\${WORKFLOW_CHECK_SLOTS:2}") checkSlots: Int = 2,
    @Value("\${WORKFLOW_OPERATION_SLOTS:2}") operationSlots: Int = 2,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val revision = AtomicLong()
    private val jobs =
        buildList<() -> Boolean> {
            require(relaySlots in 1..8) { "WORKFLOW_RELAY_SLOTS는 1~8이어야 합니다" }
            require(checkSlots in 1..8) { "WORKFLOW_CHECK_SLOTS는 1~8이어야 합니다" }
            require(operationSlots in 1..8) { "WORKFLOW_OPERATION_SLOTS는 1~8이어야 합니다" }
            repeat(relaySlots) {
                add {
                    var delivered = 0
                    while (delivered < 4 && executor.accepting() && !Thread.currentThread().isInterrupted) {
                        if (!events.relayNext(clock.instant())) break
                        delivered++
                    }
                    delivered > 0
                }
            }
            add { controls?.enabled("readiness") != false && webhooks.readinessNext() }
            add { changeEnabled() && confirmations.runNext() }
            add { changeEnabled() && problems.runNext() }
            add { changeEnabled() && finals.runNext() }
            add(proposals::runNext)
            add(access::runNext)
            add(notices::runNext)
            repeat(checkSlots) { add { commandBus.execute(ExecuteCheckCommand()) } }
            repeat(operationSlots) { add { commandBus.execute(ExecuteOperationCommand()) } }
        }
    private val tasks = Array(jobs.size) { CompletableFuture.completedFuture(false) }

    private val idleTicks = IntArray(jobs.size) { 3 }

    private var previousActive: Int? = null

    private fun resumeAll(): Boolean {
        var active: Int? = null
        for ((index, task) in tasks.withIndex()) {
            if (!task.isDone || task.isCompletedExceptionally || (task.getNow(false) && active != null)) {
                previousActive = null
                return true
            }
            if (task.getNow(false)) active = index
        }
        val changed = active != null && active != previousActive
        previousActive = active
        return changed
    }

    @Volatile
    private var started = controls == null

    fun activate() {
        started = true
    }

    private fun changeEnabled() = controls?.enabled("room-change") != false

    @Synchronized
    fun poll(scheduled: Boolean = false): List<CompletableFuture<Boolean>> {
        if (started && executor.accepting()) {
            val pollAll = resumeAll() || !scheduled
            jobs.forEachIndexed { i, job ->
                val previous = tasks[i]
                if (previous.isDone) {
                    if (!pollAll && !previous.isCompletedExceptionally && !previous.getNow(false) && ++idleTicks[i] < 4) {
                        return@forEachIndexed
                    }
                    idleTicks[i] = 0
                    try {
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
                            }, executor::execute)
                    } catch (e: RejectedExecutionException) {
                        if (executor.accepting()) throw e
                        return tasks.toList()
                    }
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
}
