package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.VerifyAssignmentCommand
import stayready.platform.application.bus.CommandBus
import stayready.platform.application.bus.EventHandler
import stayready.readiness.application.event.CheckCompletedEvent

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentReviewEventHandler(
    private val commandBus: CommandBus,
) : EventHandler<CheckCompletedEvent> {
    override fun handle(event: CheckCompletedEvent) {
        if (event.cancelled) return
        val ticket = event.work.ticket
        commandBus.execute(VerifyAssignmentCommand(ticket.property, ticket.reservation, event.at))
    }
}
