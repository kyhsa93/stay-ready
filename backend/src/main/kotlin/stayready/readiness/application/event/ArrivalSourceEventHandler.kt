package stayready.readiness.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.readiness.application.command.ImpactedArrivalLock
import stayready.readiness.application.command.StartCheckCommand
import stayready.readiness.application.command.StartCheckCommandHandler

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class ArrivalSourceEventHandler(
    private val checks: StartCheckCommandHandler,
    private val arrivals: ImpactedArrivalLock,
) {
    fun handle(event: ArrivalSourceEvent) {
        val (fact, day) = event
        for (reservation in arrivals.lockTargets(fact, day)) {
            checks.execute(StartCheckCommand(fact.event.propertyId, reservation, "event"))
        }
    }
}
