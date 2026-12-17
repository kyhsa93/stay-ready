package stayready.readiness.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.stereotype.Component
import stayready.readiness.application.worker.BatchWorker
import stayready.shared.clock.application.VirtualClock
import java.time.Clock
import java.util.concurrent.atomic.AtomicInteger

@Component
@EnableScheduling
@ConditionalOnProperty(name = ["MYSQL_HOST", "E2E_URLS"])
class BatchScheduler(
    private val worker: BatchWorker,
    private val clock: Clock,
) {
    @Bean
    fun batchTimer() =
        ThreadPoolTaskScheduler().apply {
            setPoolSize(2)
            setThreadNamePrefix("stayready-batch-timer-")
        }

    private val idleTicks = AtomicInteger()
    private var lastMinute = clock.instant().epochSecond / 60

    @Scheduled(scheduler = "batchTimer", fixedDelay = 1000)
    fun schedule() {
        if (clock is VirtualClock) return
        val minute = clock.instant().epochSecond / 60
        if (minute <= lastMinute) return
        worker.scheduleCurrentMinute()
        lastMinute = minute
        idleTicks.set(0)
    }

    @Scheduled(scheduler = "batchTimer", fixedDelay = 500)
    fun poll() {
        if (idleTicks.getAndUpdate { ticks -> if (ticks > 0) ticks - 1 else POLLING } > 0) return
        val busy = worker.runPending()
        idleTicks.compareAndSet(POLLING, if (busy) 0 else 3)
    }

    private companion object {
        const val POLLING = -1
    }
}
