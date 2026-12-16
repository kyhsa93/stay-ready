package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler
import stayready.readiness.application.command.ImpactedArrivalLock
import stayready.readiness.application.command.StartCheckCommand

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ArrivalSourceEventHandler(
    private val commandBus: CommandBus,
    private val arrivals: ImpactedArrivalLock,
) : EventHandler<ArrivalSourceEvent> {
    override fun handle(event: ArrivalSourceEvent) {
        val (fact, day) = event
        for (reservation in arrivals.lockTargets(fact, day)) {
            commandBus.execute(StartCheckCommand(fact.event.propertyId, reservation, "event"))
        }
    }
}
