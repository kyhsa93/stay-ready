package stayready.reporting.application.control

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.dispatch.application.Attempt
import stayready.dispatch.application.Command
import stayready.dispatch.application.DispatchControl
import stayready.dispatch.application.DispatchGuard
import stayready.readiness.application.command.BatchControl
import stayready.readiness.application.command.CheckControl
import stayready.readiness.application.command.CheckWork
import stayready.readiness.application.command.ExecuteBatchCommand
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@Component
@ConditionalOnProperty(name = ["E2E_CONTROL_ENABLED"], havingValue = "1")
class LocalControls :
    CheckControl,
    BatchControl,
    DispatchGuard,
    DispatchControl {
    private val operations = ConcurrentHashMap.newKeySet<String>()
    private val subscribers = ConcurrentHashMap.newKeySet<String>()
    private val failedChecks = ConcurrentHashMap.newKeySet<String>()
    private val failedBatches = ConcurrentHashMap.newKeySet<String>()
    val checks = Hold()
    val handoffs = Hold()

    fun pauseDispatcher(
        kind: String,
        paused: Boolean,
    ) = if (paused) operations.add(kind) else operations.remove(kind)

    fun pauseSubscriber(
        id: String,
        paused: Boolean,
    ) = if (paused) subscribers.add(id) else subscribers.remove(id)

    fun enabled(id: String) = id !in subscribers

    fun failCheck(trigger: String) = failedChecks.add(trigger)

    fun failBatch(id: String) = failedBatches.add(id)

    override fun fail(command: ExecuteBatchCommand) = failedBatches.remove(command.checkId)

    override fun beforeCommit(work: CheckWork): String? {
        checks.arrive("before-commit", work.ticket.id, work.ticket.reservation, work.trigger)
        return if (failedChecks.remove(work.trigger)) "check-execution-failed" else null
    }

    override fun prepare(attempt: Attempt): Boolean {
        handoffs.arrive("before-handoff", attempt.key, attempt.command.kind)
        return "*" !in operations && attempt.command.kind !in operations
    }

    override fun eligible(command: Command) = true

    override fun afterHandoff(attempt: Attempt) = handoffs.arrive("after-handoff", attempt.key, attempt.command.kind)
}

class Hold {
    private class Barrier(
        val point: String,
        val target: String,
    ) {
        val id = AtomicReference<String>()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    private val active = AtomicReference<Barrier>()

    fun arm(
        point: String,
        target: String,
    ) {
        require(active.compareAndSet(null, Barrier(point, target)))
    }

    fun arrive(
        point: String,
        id: String,
        vararg targets: String,
    ) {
        val current = active.get() ?: return
        if (current.point != point || current.target !in targets || !current.id.compareAndSet(null, id)) return
        current.reached.countDown()
        try {
            check(current.release.await(60, TimeUnit.SECONDS))
        } finally {
            active.compareAndSet(current, null)
        }
    }

    fun await(
        point: String,
        id: String,
    ) {
        val current = requireNotNull(active.get())
        require(current.point == point && current.reached.await(8, TimeUnit.SECONDS) && current.id.get() == id)
    }

    fun release(
        point: String,
        id: String,
    ) {
        val current = requireNotNull(active.get())
        require(current.point == point && (current.id.get() == id || current.target == id))
        active.compareAndSet(current, null)
        current.release.countDown()
    }
}
