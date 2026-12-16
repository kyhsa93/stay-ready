package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.ApiFailure
import stayready.platform.application.BusinessDay
import stayready.platform.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleBatchCommandHandler(
    private val tx: Transactions,
    private val schedule: BatchSchedule,
    private val clock: Clock,
) {
    fun execute(command: ScheduleBatchCommand): Boolean =
        tx.write {
            val (property, id, date) = command
            val zone = schedule.lockTimeZone(property) ?: throw ApiFailure.missing()
            val previous = schedule.scheduledDate(property, id)
            if (previous != null) {
                if (previous != date) throw ApiFailure(409, "idempotency-conflict", "저장된 요청과 다릅니다.")
                return@write false
            }
            val now = clock.instant()
            if (BusinessDay.at(now, zone).date != date) throw ApiFailure(400, "invalid-parameter", "지점 현지 당일만 요청할 수 있습니다.")
            schedule.insert(command, now)
            true
        }
}
