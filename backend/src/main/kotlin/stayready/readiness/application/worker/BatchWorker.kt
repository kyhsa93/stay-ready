package stayready.readiness.application.worker

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.BusinessDay
import stayready.readiness.application.command.BatchQueue
import stayready.readiness.application.command.ExecuteBatchCommandHandler
import stayready.readiness.application.command.ScheduleBatchCommand
import stayready.readiness.application.command.ScheduleBatchCommandHandler
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class BatchWorker(
    private val queue: BatchQueue,
    private val schedule: ScheduleBatchCommandHandler,
    private val execute: ExecuteBatchCommandHandler,
    private val clock: Clock,
) {
    fun scheduleCurrentMinute() {
        val now = clock.instant()
        for ((property, zone) in queue.zones()) {
            val day = BusinessDay.at(now, zone)
            schedule.execute(ScheduleBatchCommand(property, "periodic-${now.epochSecond / 60}", day.date))
        }
    }

    fun runPending() {
        for (batch in queue.pending()) execute.execute(batch)
    }
}
