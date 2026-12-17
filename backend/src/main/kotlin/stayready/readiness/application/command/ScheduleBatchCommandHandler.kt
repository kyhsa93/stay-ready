package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.domain.Batch
import stayready.readiness.domain.BatchDecision
import stayready.readiness.domain.BatchRepository
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.security.application.ApiFailure
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ScheduleBatchCommandHandler(
    private val tx: Transactions,
    private val schedule: BatchRepository,
    private val clock: Clock,
) : CommandHandler<ScheduleBatchCommand, Boolean> {
    override fun execute(command: ScheduleBatchCommand): Boolean =
        tx.write {
            val (property, id, date) = command
            val zone = schedule.lockTimeZone(property) ?: throw ApiFailure.missing()
            val previous = schedule.lockBatch(property, id)
            when (val decision = Batch.schedule(property, id, date, zone, clock.instant(), previous)) {
                BatchDecision.Replay -> {
                    false
                }

                BatchDecision.Conflict -> {
                    throw ApiFailure(409, "idempotency-conflict", "저장된 요청과 다릅니다.")
                }

                BatchDecision.WrongDay -> {
                    throw ApiFailure(400, "invalid-parameter", "지점 현지 당일만 요청할 수 있습니다.")
                }

                is BatchDecision.Accepted -> {
                    schedule.saveBatch(decision.batch)
                    true
                }
            }
        }
}
