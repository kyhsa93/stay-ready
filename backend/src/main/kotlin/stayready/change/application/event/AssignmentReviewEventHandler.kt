package stayready.change.application.event

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import stayready.change.application.command.VerifyAssignmentCommand
import stayready.change.application.command.VerifyAssignmentCommandHandler
import stayready.readiness.application.command.CheckEffect
import stayready.readiness.application.event.CheckCompletedEvent

@Component
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class AssignmentReviewEventHandler(
    private val verify: VerifyAssignmentCommandHandler,
) : CheckEffect {
    override fun handle(event: CheckCompletedEvent) {
        val ticket = event.work.ticket
        verify.execute(VerifyAssignmentCommand(ticket.property, ticket.reservation, event.at))
    }
}
