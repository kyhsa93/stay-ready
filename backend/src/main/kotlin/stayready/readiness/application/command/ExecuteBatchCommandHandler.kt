package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.application.adapter.PmsAdapter
import stayready.readiness.domain.Batch
import stayready.readiness.domain.BatchRepository
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.http.application.Snapshot
import stayready.shared.transaction.application.Transactions
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ExecuteBatchCommandHandler(
    private val queue: BatchQueue,
    private val pms: PmsAdapter,
    private val batches: BatchRepository,
    private val commandBus: CommandBus,
    private val tx: Transactions,
    private val clock: Clock,
    private val controls: List<BatchControl> = emptyList(),
) : CommandHandler<ExecuteBatchCommand, Boolean> {
    private val active = ConcurrentHashMap.newKeySet<ExecuteBatchCommand>()

    override fun execute(command: ExecuteBatchCommand): Boolean {
        if (!active.add(command)) return false
        try {
            val initial = batches.findBatch(command.propertyId, command.checkId) ?: return false
            if (!initial.pending) return false
            val results =
                try {
                    if (initial.includes(clock.instant()) && controls.none { it.fail(command) }) process(initial) else null
                } catch (_: RuntimeException) {
                    null
                }
            return tx.write {
                val batch = batches.lockBatch(command.propertyId, command.checkId) ?: return@write false
                if (!batch.finish(results, clock.instant())) return@write false
                batches.saveBatch(batch)
                true
            }
        } finally {
            active.remove(command)
        }
    }

    private fun process(batch: Batch): List<String?>? {
        val list = pms.arrivals(batch.propertyId, batch.date) as? Snapshot.Complete ?: return null
        val statuses = mutableListOf<String?>()
        for (arrival in list.items.distinctBy { it.id }) {
            val result = commandBus.execute(RegisterBatchArrivalCommand(batch.propertyId, batch.checkId, arrival))
            val id =
                when (result) {
                    is StartCheckResult.Started -> result.ticket.id
                    is StartCheckResult.Replay -> result.id
                    StartCheckResult.Ineligible -> continue
                }
            commandBus.execute(ExecuteCheckCommand(id))
            statuses.add(queue.checkStatus(id))
        }
        return statuses
    }
}
