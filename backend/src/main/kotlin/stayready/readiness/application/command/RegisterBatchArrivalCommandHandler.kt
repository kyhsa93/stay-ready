package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.Transactions
import stayready.readiness.domain.BatchArrival
import stayready.readiness.domain.BatchArrivalRepository
import stayready.readiness.domain.BatchRepository
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RegisterBatchArrivalCommandHandler(
    private val batches: BatchRepository,
    private val arrivals: BatchArrivalRepository,
    private val start: StartCheckCommandHandler,
    private val tx: Transactions,
    private val clock: Clock,
) {
    fun execute(command: RegisterBatchArrivalCommand): StartCheckResult =
        tx.write {
            val batch = batches.lockBatch(command.propertyId, command.checkId) ?: return@write StartCheckResult.Ineligible
            val source = command.arrival
            val arrival =
                BatchArrival.register(
                    batch,
                    source.id,
                    source.reservationVersion,
                    source.requiredRoomGrade,
                    source.checkInAt,
                    source.checkOutDate,
                    source.status,
                    clock.instant(),
                ) ?: return@write StartCheckResult.Ineligible
            arrivals.saveBatchArrival(arrival)
            start.execute(StartCheckCommand(command.propertyId, source.id, "scheduled", batchId = command.checkId))
        }
}
