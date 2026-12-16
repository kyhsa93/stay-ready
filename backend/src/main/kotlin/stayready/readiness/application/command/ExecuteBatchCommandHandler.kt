package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.BusinessDay
import stayready.platform.application.Snapshot
import stayready.platform.application.Transactions
import stayready.readiness.application.adapter.Arrival
import stayready.readiness.application.adapter.PmsAdapter
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ExecuteBatchCommandHandler(
    private val queue: BatchQueue,
    private val pms: PmsAdapter,
    private val start: StartCheckCommandHandler,
    private val checks: ExecuteCheckCommandHandler,
    private val tx: Transactions,
    private val clock: Clock,
    private val controls: List<BatchControl> = emptyList(),
) {
    private val active = ConcurrentHashMap.newKeySet<ExecuteBatchCommand>()

    fun execute(command: ExecuteBatchCommand): Boolean {
        if (!active.add(command)) return false
        try {
            val (date, zone) = queue.target(command) ?: return false
            val day = BusinessDay.at(clock.instant(), zone)
            val success =
                try {
                    date == day.date && controls.none { it.fail(command) } && process(command, day)
                } catch (_: RuntimeException) {
                    false
                }
            queue.finish(command, success, clock.instant())
            return true
        } finally {
            active.remove(command)
        }
    }

    private fun process(
        command: ExecuteBatchCommand,
        day: BusinessDay,
    ): Boolean {
        val list = pms.arrivals(command.propertyId, day.date) as? Snapshot.Complete ?: return false
        var success = true
        for (arrival in list.items.distinctBy { it.id }) {
            if (arrival.status != "confirmed" || arrival.checkInAt !in day) continue
            if (clock.instant() !in day) return false
            if (!checkArrival(command, day, arrival)) success = false
        }
        return success
    }

    private fun checkArrival(
        command: ExecuteBatchCommand,
        day: BusinessDay,
        arrival: Arrival,
    ): Boolean {
        val property = command.propertyId
        val result =
            tx.write {
                queue.ensureArrival(property, day.date, arrival)
                start.execute(StartCheckCommand(property, arrival.id, "scheduled", batchId = command.checkId))
            }
        val id =
            when (result) {
                is StartCheckResult.Started -> result.ticket.id
                is StartCheckResult.Replay -> result.id
                StartCheckResult.Ineligible -> return true
            }
        checks.execute(ExecuteCheckCommand(id))
        return queue.checkStatus(id) in setOf("completed", "superseded")
    }
}
