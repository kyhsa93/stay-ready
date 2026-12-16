package stayready.readiness.application.command

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.delivery.application.event.ReservationCancelledEvent
import stayready.platform.application.Transactions
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.CommandHandler
import stayready.platform.application.bus.EventBus
import stayready.readiness.domain.ReadinessCaseRepository
import java.time.Clock

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class CancelReservationCommandHandler(
    private val cases: ReadinessCaseRepository,
    private val commandBus: CommandBus,
    private val tx: Transactions,
    private val clock: Clock,
    private val publisher: EventBus,
) : CommandHandler<CancelReservationCommand, Boolean> {
    override fun execute(command: CancelReservationCommand): Boolean {
        val (property, reservation, version) = command
        return tx.withArrivalLock(property, reservation) {
            val event = ReservationCancelledEvent(property, reservation, version, clock.instant())
            val case = cases.lockCase(property, reservation) ?: return@withArrivalLock false
            if (!case.cancel(version)) return@withArrivalLock false
            cases.saveReadinessCase(case)
            commandBus.execute(CloseProblemsCommand(property, reservation, event.occurredAt))
            publisher.publish(event)
            true
        } ?: false
    }
}
