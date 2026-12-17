package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import stayready.readiness.application.worker.BatchWorker
import stayready.shared.clock.application.VirtualClock
import java.time.Clock

@Component
@EnableScheduling
@ConditionalOnProperty(name = ["MYSQL_HOST", "E2E_URLS"])
class BatchScheduler(
    private val worker: BatchWorker,
    private val clock: Clock,
) {
    private var lastMinute = clock.instant().epochSecond / 60

    @Scheduled(fixedDelay = 1000)
    fun schedule() {
        if (clock is VirtualClock) return
        val minute = clock.instant().epochSecond / 60
        if (minute <= lastMinute) return
        worker.scheduleCurrentMinute()
        lastMinute = minute
    }

    @Scheduled(fixedDelay = 500)
    fun poll() = worker.runPending()
}
