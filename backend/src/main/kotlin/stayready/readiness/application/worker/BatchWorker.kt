package stayready.readiness.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.application.command.BatchQueue
import stayready.readiness.application.command.ScheduleBatchCommand
import stayready.shared.arrival.application.BusinessDay
import stayready.shared.cqrs.application.CommandBus
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class BatchWorker(
    private val queue: BatchQueue,
    private val commandBus: CommandBus,
    private val clock: Clock,
) {
    fun scheduleCurrentMinute() {
        val now = clock.instant()
        for ((property, zone) in queue.zones()) {
            val day = BusinessDay.at(now, zone)
            commandBus.execute(ScheduleBatchCommand(property, "periodic-${now.epochSecond / 60}", day.date))
        }
    }

    fun runPending(): Boolean {
        val batches = queue.pending()
        for (batch in batches) commandBus.execute(batch)
        return batches.isNotEmpty()
    }
}
