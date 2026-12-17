package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.domain.BatchArrival
import stayready.readiness.domain.BatchArrivalRepository
import stayready.readiness.domain.BatchRepository
import stayready.shared.cqrs.application.CommandBus
import stayready.shared.cqrs.application.CommandHandler
import stayready.shared.transaction.application.Transactions
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RegisterBatchArrivalCommandHandler(
    private val batches: BatchRepository,
    private val arrivals: BatchArrivalRepository,
    private val commandBus: CommandBus,
    private val tx: Transactions,
    private val clock: Clock,
) : CommandHandler<RegisterBatchArrivalCommand, StartCheckResult> {
    override fun execute(command: RegisterBatchArrivalCommand): StartCheckResult =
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
            commandBus.execute(StartCheckCommand(command.propertyId, source.id, "scheduled", batchId = command.checkId))
        }
}
